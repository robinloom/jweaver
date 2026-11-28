/*
 * Copyright (C) 2026 Robin Kösters
 * mail[at]robinloom[dot]com
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *         http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.robinloom.jweaver.dictionary.java.security;

import com.robinloom.jweaver.TypeWeaver;
import com.robinloom.jweaver.WeavingContext;
import org.jspecify.annotations.Nullable;

import java.security.*;
import java.security.interfaces.DSAKey;
import java.security.interfaces.ECKey;
import java.security.interfaces.RSAKey;
import java.security.spec.ECGenParameterSpec;
import java.util.HexFormat;
import java.util.Map;

public class KeyWeaver extends TypeWeaver {

    private static final HexFormat HEX = HexFormat.of().withUpperCase();

    @Override
    public Class<?> targetType() {
        return Key.class;
    }

    @Override
    public String weave(Object object, WeavingContext ctx) {
        Key key = (Key) object;

        String type = typeOf(key);
        String algorithm = safe(key.getAlgorithm());

        StringBuilder sb = new StringBuilder(type);
        sb.append("[").append(algorithm);

        switch (key) {
            case ECKey ecKey -> sb.append(", ").append(tryGetCurveName(ecKey));
            case RSAKey rsaKey -> sb.append(", ").append(rsaBits(rsaKey));
            case DSAKey dsaKey -> sb.append(", ").append(dsaBits(dsaKey));
            default -> {
            }
        }

        sb.append(", ")
          .append(fingerprint(key))
          .append("]");

        return sb.toString();
    }

    private String typeOf(Key key) {
        if (key instanceof PublicKey) {
            return "PublicKey";
        }
        if (key instanceof PrivateKey) {
            return "PrivateKey";
        }
        return "Key";
    }

    private String rsaBits(RSAKey key) {
        return key.getModulus().bitLength() + " bits";
    }

    /**
     * Some JDKs (e.g. 21) report well-known curves by OID instead of by name.
     * Translate them so the output does not depend on the JDK version.
     */
    private static final Map<String, String> CURVE_NAMES = Map.of(
            "1.2.840.10045.3.1.7", "secp256r1",
            "1.3.132.0.34", "secp384r1",
            "1.3.132.0.35", "secp521r1",
            "1.3.132.0.10", "secp256k1");

    public String tryGetCurveName(ECKey key) {
        try {
            AlgorithmParameters params = AlgorithmParameters.getInstance("EC");
            params.init(key.getParams());
            String name = params.getParameterSpec(ECGenParameterSpec.class).getName();
            return CURVE_NAMES.getOrDefault(name, name);
        }  catch (Exception e) {
            return ecBits(key);
        }
    }

    private String ecBits(ECKey key) {
        return key.getParams().getCurve().getField().getFieldSize() + " bits";
    }

    private String dsaBits(DSAKey key) {
        return key.getParams().getP().bitLength() + " bits";
    }

    private @Nullable String fingerprint(Key key) {
        try {
            byte[] encoded = key.getEncoded();
            if (encoded == null) {
                return null;
            }

            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(encoded);

            return toHex(hash);
        } catch (Exception e) {
            return null;
        }
    }

    private String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();

        for (byte aByte : bytes) {
            sb.append(HEX.toHexDigits(aByte));
            sb.append(":");
        }

        return sb.toString();
    }

    private String safe(@Nullable String value) {
        return value != null ? value : "?";
    }
}
