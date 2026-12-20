package com.terminalfinder.local;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import java.net.InetAddress;
import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.RSAKeyGenParameterSpec;
import java.util.Arrays;
import java.util.Map;
import java.util.Locale;

final class AlarmIdentity {
    private static final String PANEL = "alarm_panel";
    private static final String EXPECTED_PANEL = "alarm_expected_panel";
    private static final String DELEGATION = "alarm_delegation";
    private static final String KEY_ALIAS = "terminalfinder.operator.v1";
    private static final int REPLAY_LIMIT = 256;
    private static final Object PANEL_LOCK = new Object();
    private static final Object KEY_LOCK = new Object();
    private static final Object REPLAY_LOCK = new Object();
    private final SharedPreferences prefs;
    private final SharedPreferences replay;

    AlarmIdentity(Context context) {
        prefs = context.getSharedPreferences(FinderService.PREF, Context.MODE_PRIVATE);
        replay = context.getSharedPreferences("alarm_replay", Context.MODE_PRIVATE);
    }

    void expectPanel(String code) {
        String normalized = code.replace("-", "").replace(" ", "").toLowerCase(Locale.ROOT);
        if (!normalized.matches("[0-9a-f]{16}")) throw new IllegalArgumentException("Invalid panel fingerprint");
        synchronized (PANEL_LOCK) {
            if (!prefs.edit().putString(EXPECTED_PANEL, normalized).commit()) {
                throw new IllegalStateException("Could not save panel fingerprint");
            }
        }
    }

    boolean paired() { return prefs.contains(PANEL); }
    boolean waitingForPanel() { return prefs.contains(EXPECTED_PANEL); }

    String offerPanel(byte[] modulus) throws GeneralSecurityException {
        PublicKey offered = AlarmAuthorization.publicKey(modulus);
        synchronized (PANEL_LOCK) {
            PublicKey current = panelKey();
            if (offered.equals(current)) {
                if (AlarmAuthorization.fingerprint(modulus).equals(prefs.getString(EXPECTED_PANEL, ""))) {
                    prefs.edit().remove(EXPECTED_PANEL).apply();
                }
                return "OK";
            }
            if (!AlarmAuthorization.fingerprint(modulus).equals(prefs.getString(EXPECTED_PANEL, ""))) {
                return waitingForPanel() || !paired() ? "CODE" : "OTHER";
            }
            String code = AlarmAuthorization.formatCode(AlarmAuthorization.PANEL_CODE, modulus);
            if (!prefs.edit().putString(PANEL, code).remove(EXPECTED_PANEL).remove(DELEGATION).commit()) {
                return "CODE";
            }
            return "OK";
        }
    }

    boolean verifyPanelProvision(Wire.Packet packet, int bodySize) throws GeneralSecurityException {
        return AlarmAuthorization.verifyProvision(panelKey(), packet, bodySize);
    }

    KeyStore operatorStore() throws Exception { return openOperatorStore(true); }

    byte[] signProvision(KeyStore store, String type, String from, String to, long stamp, String nonce,
                         byte[] body) throws Exception {
        return AlarmAuthorization.signProvision((PrivateKey) store.getKey(KEY_ALIAS, null),
                type, from, to, stamp, nonce, body);
    }

    void acceptCredential(Wire.Packet packet, InetAddress address) throws Exception {
        synchronized (PANEL_LOCK) {
            PublicKey panel = panelKey();
            if (!AlarmAuthorization.verifyProvision(panel, packet, AlarmAuthorization.CERT_BYTES)) {
                throw new GeneralSecurityException("Untrusted assignment");
            }
            byte[] wire = Arrays.copyOf(packet.payload, AlarmAuthorization.CERT_BYTES);
            AlarmAuthorization.Credential certificate = AlarmAuthorization.verifyCredential(wire, panel);
            if (!certificate.usableBy(prefs.getString("id", ""), address, System.currentTimeMillis())
                    || !Arrays.equals(operatorModulus(openOperatorStore(false)), certificate.modulus())) {
                throw new GeneralSecurityException("Credential does not belong to this terminal or IP");
            }
            if (!prefs.edit().putString(DELEGATION, AlarmAuthorization.formatCode(AlarmAuthorization.DELEGATE_CODE, wire)).commit()) {
                throw new IllegalStateException("Could not store the credential");
            }
        }
    }

    boolean hasDelegation(String id, InetAddress address, long now) {
        try {
            AlarmAuthorization.Credential credential = storedCredential();
            return credential != null && credential.usableBy(id, address, now);
        } catch (IllegalArgumentException error) {
            return false;
        }
    }

    byte[] signDelegated(String id, String target, InetAddress local, long stamp, String nonce) throws Exception {
        AlarmAuthorization.Credential credential = storedCredential();
        if (credential == null || !credential.usableBy(id, local, stamp)) {
            throw new GeneralSecurityException("The delegation is unavailable at this IP address");
        }
        PrivateKey key = (PrivateKey) openOperatorStore(false).getKey(KEY_ALIAS, null);
        return AlarmAuthorization.signDelegated(key, credential, id, target, stamp, nonce);
    }

    boolean authorize(Wire.Packet packet, InetAddress source, long now) {
        try {
            if (packet.payload.length == 0
                    || !AlarmAuthorization.verifyRing(panelKey(), packet, source, now)) return false;
            synchronized (REPLAY_LOCK) { return claimNonce(packet, now); }
        } catch (GeneralSecurityException | IllegalArgumentException error) {
            return false;
        }
    }

    private boolean claimNonce(Wire.Packet packet, long now) {
        String nonceKey = packet.from + ":" + packet.nonce;
        Map<String, ?> saved = replay.getAll();
        SharedPreferences.Editor edit = replay.edit();
        int retained = 0;
        for (Map.Entry<String, ?> entry : saved.entrySet()) {
            Object value = entry.getValue();
            if (!(value instanceof Long) || (Long) value < now) edit.remove(entry.getKey());
            else {
                if (entry.getKey().equals(nonceKey)) return false;
                retained++;
            }
        }
        if (retained >= REPLAY_LIMIT) return false;
        return edit.putLong(nonceKey, packet.stamp + Wire.MAX_AGE).commit();
    }

    private PublicKey panelKey() throws GeneralSecurityException {
        String saved = prefs.getString(PANEL, "");
        if (saved.isEmpty()) return null;
        return AlarmAuthorization.publicKey(
                AlarmAuthorization.parseCode(saved, AlarmAuthorization.PANEL_CODE, AlarmAuthorization.RSA_BYTES));
    }

    private AlarmAuthorization.Credential storedCredential() {
        String stored = prefs.getString(DELEGATION, "");
        if (stored.isEmpty()) return null;
        return AlarmAuthorization.readCredential(
                AlarmAuthorization.parseCode(stored, AlarmAuthorization.DELEGATE_CODE, AlarmAuthorization.CERT_BYTES));
    }

    private static KeyStore openOperatorStore(boolean create) throws Exception {
        synchronized (KEY_LOCK) {
            KeyStore store = KeyStore.getInstance("AndroidKeyStore");
            store.load(null);
            if (!store.containsAlias(KEY_ALIAS)) {
                if (!create) throw new GeneralSecurityException("Terminal private key is missing");
                KeyPairGenerator generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore");
                generator.initialize(new KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_SIGN)
                        .setAlgorithmParameterSpec(new RSAKeyGenParameterSpec(2048, RSAKeyGenParameterSpec.F4))
                        .setDigests(KeyProperties.DIGEST_SHA256)
                        .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1).build());
                generator.generateKeyPair();
            }
            return store;
        }
    }

    static byte[] operatorModulus(KeyStore store) throws GeneralSecurityException {
        RSAPublicKey key = (RSAPublicKey) store.getCertificate(KEY_ALIAS).getPublicKey();
        byte[] bytes = key.getModulus().toByteArray();
        return bytes.length == AlarmAuthorization.RSA_BYTES + 1 && bytes[0] == 0
                ? Arrays.copyOfRange(bytes, 1, bytes.length) : bytes;
    }
}
