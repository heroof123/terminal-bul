package com.terminalfinder.local;

import java.math.BigInteger;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.RSAPublicKeySpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;

final class AlarmAuthorization {
    static final String PANEL_CODE = "TBP1-";
    static final String DELEGATE_CODE = "TBD1-";
    static final int RSA_BYTES = 256;
    static final int CERT_BODY_BYTES = 16 + 4 + 8 + 8 + RSA_BYTES;
    static final int CERT_BYTES = CERT_BODY_BYTES + RSA_BYTES;
    static final int PANEL_PACKET = 1;
    static final int DELEGATE_PACKET = 2;
    private static final long MAX_DELEGATION = 90L * 24 * 60 * 60 * 1000;
    private static final byte[] CERT_DOMAIN = "TerminalBul/delegate/v1|".getBytes(StandardCharsets.US_ASCII);

    record Credential(UUID id, byte[] address, long issued, long expires, byte[] modulus, byte[] wire) {
        boolean usableBy(String deviceId, InetAddress source, long now) {
            return id.toString().equals(deviceId) && source instanceof Inet4Address
                    && Arrays.equals(address, source.getAddress())
                    && issued <= now + Wire.MAX_AGE && now < expires;
        }
    }

    static String formatCode(String prefix, byte[] bytes) {
        return prefix + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static byte[] parseCode(String code, String prefix, int length) {
        String text = code.trim();
        if (!text.startsWith(prefix) || text.length() > prefix.length() + ((length + 2) / 3) * 4) {
            throw new IllegalArgumentException("Invalid authorization code");
        }
        byte[] bytes = Base64.getUrlDecoder().decode(text.substring(prefix.length()));
        if (bytes.length != length) throw new IllegalArgumentException("Invalid authorization code length");
        return bytes;
    }

    static PublicKey publicKey(byte[] modulus) throws GeneralSecurityException {
        if (modulus.length != RSA_BYTES || (modulus[0] & 0x80) == 0 || (modulus[RSA_BYTES - 1] & 1) == 0) {
            throw new IllegalArgumentException("Invalid RSA modulus");
        }
        return KeyFactory.getInstance("RSA").generatePublic(
                new RSAPublicKeySpec(new BigInteger(1, modulus), BigInteger.valueOf(65537L)));
    }

    static String fingerprint(byte[] modulus) throws GeneralSecurityException {
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(modulus);
        StringBuilder code = new StringBuilder(16);
        for (int i = 0; i < 8; i++) {
            code.append(Character.forDigit((hash[i] & 0xff) >>> 4, 16));
            code.append(Character.forDigit(hash[i] & 0xf, 16));
        }
        return code.toString();
    }

    private static byte[] provisionHeader(String type, String from, String to, long stamp, String nonce) {
        return ("TerminalBul/provision/v1|" + type + "|" + from + "|" + to + "|" + stamp + "|" + nonce + "|")
                .getBytes(StandardCharsets.US_ASCII);
    }

    static boolean verifyProvision(PublicKey key, Wire.Packet packet, int bodySize) throws GeneralSecurityException {
        if (key == null || packet.payload.length != bodySize + RSA_BYTES) return false;
        Signature verifier = Signature.getInstance("SHA256withRSA");
        verifier.initVerify(key);
        verifier.update(provisionHeader(packet.type, packet.from, packet.to, packet.stamp, packet.nonce));
        verifier.update(packet.payload, 0, bodySize);
        return verifier.verify(packet.payload, bodySize, RSA_BYTES);
    }

    static byte[] signProvision(PrivateKey key, String type, String from, String to, long stamp, String nonce,
                                byte[] body) throws GeneralSecurityException {
        Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initSign(key);
        signature.update(provisionHeader(type, from, to, stamp, nonce));
        signature.update(body);
        byte[] signed = signature.sign();
        if (signed.length != RSA_BYTES) throw new GeneralSecurityException("Invalid signature size");
        return ByteBuffer.allocate(body.length + RSA_BYTES).put(body).put(signed).array();
    }

    static Credential readCredential(byte[] certificate) {
        if (certificate.length != CERT_BYTES) throw new IllegalArgumentException("Invalid credential size");
        ByteBuffer data = ByteBuffer.wrap(certificate);
        UUID id = new UUID(data.getLong(), data.getLong());
        byte[] address = new byte[4];
        data.get(address);
        long issued = data.getLong();
        long expires = data.getLong();
        byte[] modulus = new byte[RSA_BYTES];
        data.get(modulus);
        if (issued <= 0 || expires <= issued || expires - issued > MAX_DELEGATION) {
            throw new IllegalArgumentException("Invalid credential times");
        }
        return new Credential(id, address, issued, expires, modulus, certificate);
    }

    static Credential verifyCredential(byte[] certificate, PublicKey panel) throws GeneralSecurityException {
        Credential parsed = readCredential(certificate);
        Signature verifier = Signature.getInstance("SHA256withRSA");
        verifier.initVerify(panel);
        verifier.update(CERT_DOMAIN);
        verifier.update(certificate, 0, CERT_BODY_BYTES);
        if (!verifier.verify(certificate, CERT_BODY_BYTES, RSA_BYTES)) {
            throw new GeneralSecurityException("Untrusted credential");
        }
        publicKey(parsed.modulus());
        return parsed;
    }

    static byte[] ringMessage(int role, String from, String to, long stamp, String nonce) {
        return ("TerminalBul/ring/v1|" + role + "|" + from + "|" + to + "|" + stamp + "|" + nonce)
                .getBytes(StandardCharsets.US_ASCII);
    }

    static byte[] signDelegated(PrivateKey signer, Credential credential, String from, String to,
                                long stamp, String nonce) throws GeneralSecurityException {
        Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initSign(signer);
        signature.update(ringMessage(DELEGATE_PACKET, from, to, stamp, nonce));
        byte[] signed = signature.sign();
        if (signed.length != RSA_BYTES) throw new GeneralSecurityException("Invalid signature size");
        return ByteBuffer.allocate(1 + CERT_BYTES + RSA_BYTES)
                .put((byte) DELEGATE_PACKET).put(credential.wire()).put(signed).array();
    }

    static boolean verifyRing(PublicKey panel, Wire.Packet packet, InetAddress source, long now)
            throws GeneralSecurityException {
        byte[] payload = packet.payload;
        if (panel == null || payload.length == 0) return false;
        int role = payload[0];
        PublicKey signer;
        int offset;
        if (role == PANEL_PACKET && payload.length == 1 + RSA_BYTES) {
            signer = panel;
            offset = 1;
        } else if (role == DELEGATE_PACKET && payload.length == 1 + CERT_BYTES + RSA_BYTES) {
            Credential credential = verifyCredential(Arrays.copyOfRange(payload, 1, 1 + CERT_BYTES), panel);
            if (!credential.usableBy(packet.from, source, now)) return false;
            signer = publicKey(credential.modulus());
            offset = 1 + CERT_BYTES;
        } else {
            return false;
        }

        Signature verifier = Signature.getInstance("SHA256withRSA");
        verifier.initVerify(signer);
        verifier.update(ringMessage(role, packet.from, packet.to, packet.stamp, packet.nonce));
        return verifier.verify(payload, offset, RSA_BYTES);
    }
}
