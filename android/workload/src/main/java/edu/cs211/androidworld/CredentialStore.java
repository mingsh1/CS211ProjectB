package edu.cs211.androidworld;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Per-device, user-provided research credential; never part of the APK or exports. */
public final class CredentialStore {
    private static final String ALIAS = "androidworld_gemini_credential";
    private final Context context;
    private final String preferences;
    public CredentialStore(Context context) { this(context, "credential"); }
    CredentialStore(Context context, String preferences) { this.context = context; this.preferences = preferences; }
    private SecretKey key() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (!store.containsAlias(ALIAS)) {
            KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
            generator.generateKey();
        }
        return (SecretKey) store.getKey(ALIAS, null);
    }
    public void save(String secret) throws Exception {
        if (secret.isBlank()) throw new IllegalArgumentException("API key is empty.");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key());
        String iv = Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP);
        String ciphertext = Base64.encodeToString(cipher.doFinal(secret.trim().getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
        if (!context.getSharedPreferences(preferences, Context.MODE_PRIVATE).edit()
                .putString("iv", iv).putString("ciphertext", ciphertext).commit()) {
            throw new java.io.IOException("Credential could not be saved.");
        }
    }
    public String load() throws Exception {
        android.content.SharedPreferences prefs = context.getSharedPreferences(preferences, Context.MODE_PRIVATE);
        if (!prefs.contains("ciphertext")) return "";
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128,
                Base64.decode(prefs.getString("iv", ""), Base64.NO_WRAP)));
        return new String(cipher.doFinal(Base64.decode(prefs.getString("ciphertext", ""), Base64.NO_WRAP)), StandardCharsets.UTF_8);
    }
    public void clear() { context.getSharedPreferences(preferences, Context.MODE_PRIVATE).edit().clear().apply(); }
}
