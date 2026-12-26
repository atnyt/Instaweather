package com.asif.abohawa;
import android.content.SharedPreferences;
import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

// API keys encrypted at rest: AES-256-GCM with a key held in
// the Android Keystore (never leaves the phone, not in prefs
// or source). Prefs hold only Base64(iv || ciphertext) under
// "<name>_enc"; the plaintext pref is removed after a
// successful encrypt. Legacy plaintext values migrate on
// first read. If the Keystore is unavailable in some
// container, an EXISTING legacy plaintext value keeps
// working (recorded in secretStoreError, shown in Safe)
// rather than breaking the feature / APP_SECRET sync, and
// migration is retried on every read. A NEW save is never
// written as plaintext: if encryption fails the previous
// stored value is kept untouched and put() returns false,
// so the caller must not claim "saved". Tradeoff: in a
// container with no working Keystore a brand-new key cannot
// be saved at all (honest failure) instead of silently
// downgrading it to plaintext at rest.
// Keys are never logged anywhere in the app.
public class SecretStore {
    private static final String ALIAS = "instaweather_secrets_v1";
    private static final String TRANSFORMATION =
        "AES/GCM/NoPadding";

    // One regeneration per process for a truly
    // unrecoverable/invalidated alias: without it every
    // future save fails forever and the user can never
    // re-enter a key. Old ciphertext under a dead key is
    // already unreadable, so nothing recoverable is lost.
    private static boolean regeneratedOnce = false;

    private static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(ALIAS)) {
            try {
                SecretKey k = (SecretKey) ks.getKey(ALIAS, null);
                if (k == null) throw new java.security
                    .UnrecoverableKeyException("null key");
                // Probe: an invalidated key returns from
                // getKey but fails cipher init.
                Cipher probe = Cipher.getInstance(TRANSFORMATION);
                probe.init(Cipher.ENCRYPT_MODE, k);
                return k;
            } catch (java.security.UnrecoverableKeyException
                    | java.security.InvalidKeyException e) {
                if (regeneratedOnce) throw e;
                regeneratedOnce = true;
                ks.deleteEntry(ALIAS);
                // fall through: generate a fresh alias once
            }
        }
        KeyGenerator kg = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        kg.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT
                | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(
                KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build());
        return kg.generateKey();
    }

    private static String encrypt(String plain) throws Exception {
        Cipher c = Cipher.getInstance(TRANSFORMATION);
        c.init(Cipher.ENCRYPT_MODE, key());
        byte[] iv = c.getIV();
        byte[] ct = c.doFinal(plain.getBytes("UTF-8"));
        byte[] out = new byte[iv.length + ct.length];
        System.arraycopy(iv, 0, out, 0, iv.length);
        System.arraycopy(ct, 0, out, iv.length, ct.length);
        // IV length prefix so decrypt needs no assumptions.
        return iv.length + ":" + Base64.encodeToString(out,
            Base64.NO_WRAP);
    }

    private static String decrypt(String stored) throws Exception {
        int colon = stored.indexOf(':');
        if (colon <= 0) throw new IllegalArgumentException("bad format");
        int ivLen = Integer.parseInt(stored.substring(0, colon));
        byte[] all = Base64.decode(stored.substring(colon + 1),
            Base64.NO_WRAP);
        // GCM IV is 12 bytes here; reject corrupt lengths
        // instead of trusting a stored prefix blindly.
        if (ivLen <= 0 || ivLen > 32 || ivLen >= all.length)
            throw new IllegalArgumentException("bad iv length");
        byte[] iv = new byte[ivLen];
        System.arraycopy(all, 0, iv, 0, ivLen);
        Cipher c = Cipher.getInstance(TRANSFORMATION);
        c.init(Cipher.DECRYPT_MODE, key(),
            new GCMParameterSpec(128, iv));
        return new String(c.doFinal(all, ivLen,
            all.length - ivLen), "UTF-8");
    }

    // Read a secret, migrating legacy plaintext to encrypted
    // storage on first read. Returns "" when absent/unreadable.
    public static synchronized String get(SharedPreferences pr,
            String name) {
        try {
            String enc = pr.getString(name + "_enc", "");
            if (enc != null && enc.length() > 0) {
                try { return decrypt(enc); }
                catch (Exception e) {
                    // Legacy plaintext fallback: if a plain
                    // copy also exists, keep working with it
                    // and re-migrate (the key may have just
                    // been regenerated above).
                    String plain = pr.getString(name, "");
                    if (plain != null && plain.length() > 0) {
                        try {
                            pr.edit().putString(name + "_enc",
                                    encrypt(plain))
                                .remove(name)
                                .remove(errorKey(name)).commit();
                        } catch (Exception e2) {
                            pr.edit().putString(errorKey(name),
                                e2.getClass().getSimpleName())
                                .apply();
                        }
                        return plain;
                    }
                    // Keep the ciphertext (may recover),
                    // report missing so the user can
                    // re-save in Safe.
                    pr.edit().putString(errorKey(name),
                        e.getClass().getSimpleName()).apply();
                    return "";
                }
            }
            String plain = pr.getString(name, "");
            if (plain == null || plain.length() == 0) return "";
            // Migrate: encrypt, commit, drop plaintext.
            try {
                String migrated = encrypt(plain);
                pr.edit().putString(name + "_enc", migrated)
                    .remove(name).remove(errorKey(name))
                    .commit();
            } catch (Exception e) {
                pr.edit().putString(errorKey(name),
                    e.getClass().getSimpleName()).apply();
                // Keep working with the existing value rather
                // than silently losing the user's key.
            }
            return plain;
        } catch (Exception e) { return ""; }
    }

    // Save a secret encrypted. NEVER falls back to plaintext
    // for a new value: on Keystore failure the previous
    // stored value (encrypted or legacy) is kept exactly as
    // it was, the error is recorded for Safe status, and
    // false is returned so no caller claims success.
    public static synchronized boolean put(SharedPreferences pr,
            String name, String value) {
        try {
            if (value == null || value.length() == 0) {
                remove(pr, name);
                return true;
            }
            try {
                String enc = encrypt(value);
                return pr.edit().putString(name + "_enc", enc)
                    .remove(name).remove(errorKey(name))
                    .commit();
            } catch (Exception e) {
                pr.edit().putString(errorKey(name),
                    e.getClass().getSimpleName()).apply();
                return false;
            }
        } catch (Exception e) { return false; }
    }

    // Per-secret error key: one secret's success must not
    // clear another secret's recorded failure.
    static String errorKey(String name) {
        return "secretStoreError_" + name;
    }

    public static synchronized void remove(SharedPreferences pr,
            String name) {
        try {
            // Commit: a removed secret must not resurrect
            // after process death.
            pr.edit().remove(name).remove(name + "_enc")
                .remove(errorKey(name)).commit();
        } catch (Exception ignored) {}
    }

    public static boolean has(SharedPreferences pr, String name) {
        return get(pr, name).length() > 0;
    }

    // Last Keystore failure, for Safe status lines. Empty
    // when the last encrypt/decrypt/migrate succeeded.
    public static String statusError(SharedPreferences pr) {
        return statusError(pr, null);
    }
    // name != null: that secret's error only. Null: first
    // per-secret error found (legacy single key included).
    public static String statusError(SharedPreferences pr,
            String name) {
        try {
            if (name != null) {
                String e = pr.getString(errorKey(name), "");
                return e == null ? "" : e;
            }
            for (java.util.Map.Entry<String, ?> en
                    : pr.getAll().entrySet()) {
                if (en.getKey().startsWith("secretStoreError_")
                        && en.getValue() instanceof String
                        && ((String) en.getValue()).length() > 0)
                    return en.getKey().substring(
                        "secretStoreError_".length())
                        + ": " + en.getValue();
            }
            String e = pr.getString("secretStoreError", "");
            return e == null ? "" : e;
        } catch (Exception e) { return ""; }
    }

    // Pure: a save may claim success only when encrypted
    // storage actually committed. Kept tiny for self-check.
    static boolean saveClaimOk(boolean encryptedCommitted) {
        return encryptedCommitted;
    }
}
