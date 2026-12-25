package com.jemcik.jemrec.probe;

import android.content.res.Configuration;
import android.os.LocaleList;

/**
 * Sets the phone's own language, as its Settings do, with nothing restarted:
 * for the emulator check of a language change, on Android 12, where an app has
 * no language of its own to set over adb (`cmd locale`, from 13). The shell
 * holds what it takes, CHANGE_CONFIGURATION and WRITE_SETTINGS. NOT shipped.
 *
 *   CLASSPATH=/data/local/tmp/voip-probe.jar app_process / \
 *       com.jemcik.jemrec.probe.LanguageProbe uk-UA
 */
public final class LanguageProbe {

    private LanguageProbe() {
    }

    public static void main(String[] args) throws Exception {
        Configuration config = new Configuration();
        config.setLocales(LocaleList.forLanguageTags(args[0]));
        Configuration.class.getField("userSetLocale").setBoolean(config, true);
        Object am = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null);
        // As com.android.internal.app.LocalePicker does, but by the shell's
        // package: a process of app_process's has none of its own.
        Class.forName("android.app.IActivityManager")
                .getMethod("updatePersistentConfigurationWithAttribution", Configuration.class, String.class, String.class)
                .invoke(am, config, "com.android.shell", null);
        System.out.println("the phone's language: " + args[0]);
    }
}
