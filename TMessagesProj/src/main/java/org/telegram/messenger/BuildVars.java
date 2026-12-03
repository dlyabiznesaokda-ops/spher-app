/*
 * This is the source code of Telegram for Android v. 7.x.x.
 * It is licensed under GNU GPL v. 2 or later.
 * You should have received a copy of the license in this archive (see LICENSE).
 *
 * Copyright Nikolai Kudashov, 2013-2020.
 */

package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import com.android.billingclient.api.ProductDetails;
import java.util.Objects;

public class BuildVars {

    // === КОНФИГУРАЦИЯ СЕТИ ДЛЯ SPHER ===
    public static boolean DEBUG_VERSION = true;
    public static String APP_SERVER_ADDRESS = "://onrender.com";
    public static int APP_SERVER_PORT = 443;
    public static final String SPHER_WEB_PROXY_ADDRESS = "my-spher-privat.onrender.com/spher";
    public static final String SPHER_WEB_PROXY_SECRET = "6ab87978267e6b44ffad81172134d257";

    public static boolean LOGS_ENABLED = true;
    public static boolean DEBUG_PRIVATE_VERSION = false;
    public static boolean USE_CLOUD_STRINGS = false;
    public static boolean CHECK_UPDATES = false;
    public static boolean NO_SCOPED_STORAGE = Build.VERSION.SDK_INT <= 29;
    public static String BUILD_VERSION_STRING = "1.0.0_Spher";

    public static int APP_ID = 4;
    public static String APP_HASH = "014b35b6184100b085b0d0572f9b5103";

    public static String SAFETYNET_KEY = "";
    public static String PLAYSTORE_APP_URL = "";
    public static String HUAWEI_STORE_URL = "";
    public static String GOOGLE_AUTH_CLIENT_ID = "";
    public static String HUAWEI_APP_ID = "";

    public static boolean IS_BILLING_UNAVAILABLE = true;
    public static boolean SUPPORTS_PASSKEYS = false;

    static {
        if (ApplicationLoader.applicationContext != null) {
            SharedPreferences sharedPreferences = ApplicationLoader.applicationContext.getSharedPreferences("systemConfig", Context.MODE_PRIVATE);
            LOGS_ENABLED = DEBUG_VERSION || sharedPreferences.getBoolean("logsEnabled", DEBUG_VERSION);
        }
    }

    public static boolean useInvoiceBilling() {
        return true;
    }

    private static boolean hasDirectCurrency() {
        return false;
    }

    public static boolean isBetaApp() {
        return false;
    }

    public static boolean isHuaweiStoreApp() {
        return false;
    }

    public static String getSmsHash() {
        return "O2P2z+/jBpJ";
    }
}
