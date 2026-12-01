package com.armory.downloadmanager;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyStore;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.spec.GCMParameterSpec;

/** Encrypts the AI key with a key held by Android's Keystore. */
final class KeyBox {
    private static final String STORE = "AndroidKeyStore";
    private static final String ALIAS = "armory-ai";
    private static final int IV = 12;

    private KeyBox() {}

    private static Key key() throws Exception {
        KeyStore store = KeyStore.getInstance(STORE);
        store.load(null);
        Key existing = store.getKey(ALIAS, null);
        if (existing != null) return existing;
        KeyGenerator maker = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE);
        maker.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build());
        return maker.generateKey();
    }

    static String seal(String secret) throws GeneralSecurityException {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key());
            byte[] iv = cipher.getIV();
            byte[] data = cipher.doFinal(secret.getBytes(StandardCharsets.UTF_8));
            byte[] all = Arrays.copyOf(iv, iv.length + data.length);
            System.arraycopy(data, 0, all, iv.length, data.length);
            return Base64.encodeToString(all, Base64.NO_WRAP);
        } catch (Exception e) {
            throw new GeneralSecurityException("Could not store the key securely", e);
        }
    }

    /** Returns "" if there is no readable key. */
    static String open(String sealed) {
        if (sealed.isEmpty()) return "";
        try {
            byte[] all = Base64.decode(sealed, Base64.NO_WRAP);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, all, 0, IV));
            return new String(cipher.doFinal(all, IV, all.length - IV), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }
}
