package com.debloattv.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import java.math.BigInteger;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;

/** The app's own ADB key. Generated once, kept in private preferences, never leaves the device. */
public final class Keys {

    private final PrivateKey privateKey;
    private final RSAPublicKey publicKey;

    private Keys(PrivateKey privateKey, RSAPublicKey publicKey) {
        this.privateKey = privateKey;
        this.publicKey = publicKey;
    }

    public PrivateKey privateKey() {
        return privateKey;
    }

    public RSAPublicKey publicKey() {
        return publicKey;
    }

    public static Keys loadOrCreate(Context context) throws Exception {
        SharedPreferences prefs = context.getSharedPreferences("adbkey", Context.MODE_PRIVATE);
        String priv = prefs.getString("priv", null);
        String mod = prefs.getString("mod", null);
        String exp = prefs.getString("exp", null);

        if (priv != null && mod != null && exp != null) {
            KeyFactory factory = KeyFactory.getInstance("RSA");
            PrivateKey privateKey = factory.generatePrivate(
                    new PKCS8EncodedKeySpec(Base64.decode(priv, Base64.NO_WRAP)));
            RSAPublicKey publicKey = (RSAPublicKey) factory.generatePublic(new RSAPublicKeySpec(
                    new BigInteger(1, Base64.decode(mod, Base64.NO_WRAP)),
                    new BigInteger(1, Base64.decode(exp, Base64.NO_WRAP))));
            return new Keys(privateKey, publicKey);
        }

        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair pair = generator.generateKeyPair();
        RSAPublicKey publicKey = (RSAPublicKey) pair.getPublic();

        prefs.edit()
                .putString("priv", Base64.encodeToString(pair.getPrivate().getEncoded(), Base64.NO_WRAP))
                .putString("mod", Base64.encodeToString(publicKey.getModulus().toByteArray(), Base64.NO_WRAP))
                .putString("exp", Base64.encodeToString(publicKey.getPublicExponent().toByteArray(),
                        Base64.NO_WRAP))
                .apply();

        return new Keys(pair.getPrivate(), publicKey);
    }
}
