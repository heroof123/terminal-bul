package com.terminalfinder.local;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

final class Wire {
    static final int PORT = 38484;
    static final int MIN_GROUP_KEY_LENGTH = 9;
    static final String PANEL_QUERY = "PANEL";
    static final int MAX_PACKET = 1400;
    static final long MAX_AGE = 60_000L;

    static String encode(String type, String from, String to, String nonce, String data, String key)
            throws GeneralSecurityException {
        return encode(type, from, to, System.currentTimeMillis(), nonce, data.getBytes(StandardCharsets.UTF_8), key);
    }

    static String encode(String type, String from, String to, long stamp, String nonce, byte[] payload, String key)
            throws GeneralSecurityException {
        String body = String.join("|", "TF1", type, from, to, Long.toString(stamp), nonce,
                Base64.getUrlEncoder().withoutPadding().encodeToString(payload));
        String encoded = body + "|" + Base64.getUrlEncoder().withoutPadding().encodeToString(mac(body, key));
        if (encoded.length() > MAX_PACKET) throw new IllegalArgumentException("Packet too large");
        return encoded;
    }

    static Packet decode(String encoded, String key, long now) throws GeneralSecurityException {
        if (encoded.length() > MAX_PACKET) throw new IllegalArgumentException();
        String[] fields = encoded.split("\\|", -1);
        if (fields.length != 8 || !fields[0].equals("TF1")
                || !fields[1].matches("HELLO|HERE|SRING|ACK|OFFER|PAIR|GRANTQ|GRANTR|GRANT|GRANTOK")) throw new IllegalArgumentException();
        byte[] signature = Base64.getUrlDecoder().decode(fields[7]);
        if (!MessageDigest.isEqual(mac(encoded.substring(0, encoded.lastIndexOf('|')), key), signature)) {
            throw new SecurityException();
        }
        requireUuid(fields[2]);
        if (!fields[3].equals("*")) requireUuid(fields[3]);
        requireUuid(fields[5]);
        long stamp = Long.parseLong(fields[4]);
        if (stamp < now - MAX_AGE || stamp > now + MAX_AGE) throw new SecurityException();
        byte[] payload = Base64.getUrlDecoder().decode(fields[6]);
        String data = fields[1].matches("SRING|OFFER|GRANTQ|GRANTR|GRANT|GRANTOK") ? "" : new String(payload, StandardCharsets.UTF_8);
        if (data.length() > 160) throw new IllegalArgumentException();
        return new Packet(fields[1], fields[2], fields[3], stamp, fields[5], data, payload);
    }

    static String nonce() { return UUID.randomUUID().toString(); }

    private static void requireUuid(String text) {
        if (!UUID.fromString(text).toString().equals(text)) throw new IllegalArgumentException();
    }

    private static byte[] mac(String body, String key) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return mac.doFinal(body.getBytes(StandardCharsets.UTF_8));
    }

    static final class Packet {
        final String type, from, to, nonce, data;
        final long stamp;
        final byte[] payload;

        Packet(String type, String from, String to, long stamp, String nonce, String data, byte[] payload) {
            this.type = type;
            this.from = from;
            this.to = to;
            this.stamp = stamp;
            this.nonce = nonce;
            this.data = data;
            this.payload = payload;
        }
    }
}
