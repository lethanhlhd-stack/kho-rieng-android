package vn.khorieng;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import com.android.apksig.ApkSigner;

import java.io.File;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.Collections;

final class LocalClone {
    private static final String KEY = "robo-local-clone";
    private LocalClone() {}

    static synchronized void install(Context context, ApplicationInfo original) throws Exception {
        if (AppFiles.hasSplits(original)) {
            throw new UnsupportedOperationException("Split APK");
        }
        File unsigned = File.createTempFile("clone-unsigned-", ".apk", context.getCacheDir());
        File signed = null;
        try {
            signed = File.createTempFile("clone-signed-", ".apk", context.getCacheDir());
            ClonePacker.pack(new File(original.sourceDir), unsigned, original.packageName + ".robo");
            sign(unsigned, signed);
            AppFiles.installPaths(context, signed.getAbsolutePath(), null);
        } finally {
            unsigned.delete();
            if (signed != null) signed.delete();
        }
    }

    private static void sign(File unsigned, File signed) throws Exception {
        KeyStore keys = KeyStore.getInstance("AndroidKeyStore");
        keys.load(null);
        if (!keys.containsAlias(KEY)) {
            KeyPairGenerator generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA,
                "AndroidKeyStore");
            generator.initialize(new KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_SIGN)
                .setKeySize(2048)
                .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA512)
                .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1,
                    KeyProperties.SIGNATURE_PADDING_RSA_PSS)
                .build());
            generator.generateKeyPair();
        }
        PrivateKey key = (PrivateKey) keys.getKey(KEY, null);
        X509Certificate certificate = (X509Certificate) keys.getCertificate(KEY);
        ApkSigner.SignerConfig signedBy = new ApkSigner.SignerConfig.Builder(KEY, key,
            Collections.singletonList(certificate)).build();
        new ApkSigner.Builder(Collections.singletonList(signedBy))
            .setInputApk(unsigned)
            .setOutputApk(signed)
            .setV1SigningEnabled(false)
            .setV2SigningEnabled(true)
            .setV3SigningEnabled(false)
            .setMinSdkVersion(26)
            .build().sign();
    }
}