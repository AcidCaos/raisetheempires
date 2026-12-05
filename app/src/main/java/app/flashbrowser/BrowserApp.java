package app.flashbrowser;

import android.app.Application;

import androidx.appcompat.app.AppCompatDelegate;

import com.google.android.material.color.DynamicColors;
import com.google.android.material.color.DynamicColorsOptions;

public class BrowserApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        BrowserPrefs.initDefaults(this);
        AppCompatDelegate.setDefaultNightMode(BrowserPrefs.nightMode(this));
        // Android 12+: Material You colors from the wallpaper (unless turned off in settings).
        DynamicColors.applyToActivitiesIfAvailable(this, new DynamicColorsOptions.Builder()
                .setPrecondition((activity, theme) -> BrowserPrefs.bool(activity, "dynamic_color", true))
                .build());
    }
}
