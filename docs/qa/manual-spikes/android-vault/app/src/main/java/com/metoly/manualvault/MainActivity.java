package com.metoly.manualvault;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Build;
import android.view.WindowInsets;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyInfo;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKeyFactory;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Manual, synthetic platform feasibility only: not the MetoChat vault. */
public final class MainActivity extends Activity {
    private static final String ALIAS = "manual-vault-spike-key";
    private static final String ABSENT_ALIAS = "manual-vault-spike-unavailable-probe";
    private static final String STRONGBOX_ALIAS = "manual-vault-spike-strongbox-probe";
    private static final String PROCESS = UUID.randomUUID().toString();
    private static final byte[] SAMPLE = "synthetic-example-not-a-real-secret".getBytes(StandardCharsets.UTF_8);
    private static final byte[] AAD = "manual-vault-spike-v1".getBytes(StandardCharsets.UTF_8);
    private SharedPreferences prefs;
    private TextView status;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("synthetic", MODE_PRIVATE);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad, pad, pad);
        // Modern Android may enforce edge-to-edge; keep controls below system bars.
        layout.setOnApplyWindowInsetsListener((view, insets) -> {
            int top;
            int bottom;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
                top = bars.top;
                bottom = bars.bottom;
            } else {
                top = insets.getSystemWindowInsetTop();
                bottom = insets.getSystemWindowInsetBottom();
            }
            view.setPadding(pad, pad + top, pad, pad + bottom);
            return insets;
        });
        status = new TextView(this);
        status.setText("Manual synthetic spike. Create, stop the app, reopen, then verify.");
        Button create = new Button(this);
        create.setText("Create synthetic record");
        create.setOnClickListener(v -> runAction(this::createRecord));
        Button verify = new Button(this);
        verify.setText("Verify after restart");
        verify.setOnClickListener(v -> runAction(this::verifyRecord));
        Button unavailable = new Button(this);
        unavailable.setText("Check unavailable synthetic key");
        unavailable.setOnClickListener(v -> runAction(this::verifyUnavailable));
        Button strongbox = new Button(this);
        strongbox.setText("Probe StrongBox backing");
        strongbox.setOnClickListener(v -> runAction(this::probeStrongBox));
        layout.addView(status, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        layout.addView(create);
        layout.addView(verify);
        layout.addView(unavailable);
        layout.addView(strongbox);
        setContentView(layout);
        layout.requestApplyInsets();
    }

    private interface Action { void run() throws Exception; }
    private void runAction(Action action) {
        try { action.run(); }
        catch (Exception error) { status.setText("FAIL: " + error.getClass().getSimpleName() + ". No plaintext fallback."); }
    }
    private KeyStore store() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        return store;
    }
    private static final class KeyUnavailable extends Exception { }
    private SecretKey existingKey(KeyStore store, String alias) throws Exception {
        java.security.Key key = store.getKey(alias, null);
        if (key == null) throw new KeyUnavailable();
        if (!(key instanceof SecretKey)) throw new IllegalStateException("Wrong key type");
        if (key.getEncoded() != null) throw new IllegalStateException("Exportable key");
        return (SecretKey) key;
    }
    private void createRecord() throws Exception {
        KeyStore store = store();
        if (store.containsAlias(ALIAS) || prefs.contains("ciphertext")) {
            status.setText("BLOCKED: existing key or record; nothing overwritten.");
            return;
        }
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build());
        generator.generateKey();
        SecretKey key = existingKey(store(), ALIAS);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key);
        cipher.updateAAD(AAD);
        byte[] ciphertext = cipher.doFinal(SAMPLE);
        boolean saved = prefs.edit().putString("iv", Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP))
                .putString("ciphertext", Base64.encodeToString(ciphertext, Base64.NO_WRAP))
                .putString("process", PROCESS).commit();
        if (!saved) throw new IllegalStateException("Record not saved");
        status.setText("CREATED. Fully stop this spike, reopen it, then verify.");
    }
    private void verifyRecord() throws Exception {
        String process = prefs.getString("process", null);
        String iv = prefs.getString("iv", null);
        String ciphertext = prefs.getString("ciphertext", null);
        if (process == null || iv == null || ciphertext == null) throw new IllegalStateException("Missing record");
        if (PROCESS.equals(process)) {
            status.setText("BLOCKED: same app process; stop and reopen before verifying.");
            return;
        }
        byte[] plaintext = decryptRecord(store(), ALIAS, iv, ciphertext);
        boolean matches = Arrays.equals(plaintext, SAMPLE);
        Arrays.fill(plaintext, (byte) 0);
        if (!matches) throw new IllegalStateException("Mismatch");
        status.setText("PASS: synthetic record opened after process restart; Keystore key not exportable.");
    }
    private byte[] decryptRecord(KeyStore store, String alias, String iv, String ciphertext) throws Exception {
        SecretKey key = existingKey(store, alias);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)));
        cipher.updateAAD(AAD);
        return cipher.doFinal(Base64.decode(ciphertext, Base64.NO_WRAP));
    }
    private void verifyUnavailable() throws Exception {
        String iv = prefs.getString("iv", null);
        String ciphertext = prefs.getString("ciphertext", null);
        if (iv == null || ciphertext == null) throw new IllegalStateException("Missing synthetic record");
        KeyStore store = store();
        if (store.containsAlias(ABSENT_ALIAS)) throw new IllegalStateException("Probe alias already exists");
        try {
            byte[] plaintext = decryptRecord(store, ABSENT_ALIAS, iv, ciphertext);
            Arrays.fill(plaintext, (byte) 0);
            throw new IllegalStateException("Unavailable key unexpectedly decrypted");
        } catch (KeyUnavailable expected) {
            if (store.containsAlias(ABSENT_ALIAS)) throw new IllegalStateException("Probe key created");
            if (!iv.equals(prefs.getString("iv", null)) || !ciphertext.equals(prefs.getString("ciphertext", null)))
                throw new IllegalStateException("Record changed");
            status.setText("PASS: missing synthetic key failed closed; no fallback or new key.");
        }
    }
    /**
     * Reports which hardware actually holds an AES key created the way the app creates its wrapping key.
     *
     * P01-003's acceptance is "key material is non-exportable <em>where supported</em>", and
     * {@code AndroidWrappingKeyProvider} asks for StrongBox on API 28+ with a documented fallback to the
     * TEE. No host test can say which of the two a given phone hands back, and the existing buttons here
     * answer only exportability and restart persistence. This asks the device directly.
     *
     * Two rules keep the probe honest. It uses its own alias, never a vault alias, so it cannot disturb
     * anything the installed app owns. And it deletes that key afterwards whatever happens, because a
     * StrongBox slot is a scarce per-app resource (a handful of keys), and leaving a probe key behind
     * could change what the real app is able to do on the same device.
     */
    private void probeStrongBox() throws Exception {
        // KeyInfo.isInsideStrongBox() and setIsStrongBoxBacked() are both API 28; below that the app's own
        // provider never requests StrongBox, so there is nothing to compare against.
        if (Build.VERSION.SDK_INT < 28) {
            status.setText("N/A: StrongBox requires API 28; this device reports " + Build.VERSION.SDK_INT
                    + ", which is the case where the app never asks for StrongBox at all.");
            return;
        }
        KeyStore store = store();
        if (store.containsAlias(STRONGBOX_ALIAS)) throw new IllegalStateException("Probe alias already exists");
        try {
            KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(STRONGBOX_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setIsStrongBoxBacked(true)
                    .setUserAuthenticationRequired(false)
                    .build());
            generator.generateKey();
            java.security.Key key = store.getKey(STRONGBOX_ALIAS, null);
            if (key == null) throw new IllegalStateException("Probe key vanished before it could be read");
            if (key.getEncoded() != null) throw new IllegalStateException("Exportable key");
            KeyInfo info = (KeyInfo) SecretKeyFactory.getInstance("AES", "AndroidKeyStore")
                    .getKeySpec(key, KeyInfo.class);
            status.setText(info.isInsideStrongBox()
                    ? "PASS: StrongBox backed the probe key and getEncoded() returned null (non-exportable), "
                    + "so a request of this shape does land in StrongBox on this device."
                    : "REPORT: the StrongBox request was accepted but KeyInfo says isInsideStrongBox()=false, "
                    + "so this device keeps the key in the TEE - the fallback the app documents. "
                    + "Non-exportable either way: getEncoded() returned null.");
        } catch (java.security.KeyStoreException refusal) {
            if (store.containsAlias(STRONGBOX_ALIAS)) {
                throw new IllegalStateException("Probe key left behind after a refused request", refusal);
            }
            status.setText("FAIL CLOSED: this device refused the StrongBox request ("
                    + refusal.getClass().getSimpleName() + "). That is the case the app handles by falling back "
                    + "to the TEE, and no key was created. Not a defect: it is the device's answer.");
        } finally {
            KeyStore cleanup = store();
            if (cleanup.containsAlias(STRONGBOX_ALIAS)) cleanup.deleteEntry(STRONGBOX_ALIAS);
        }
    }
}
