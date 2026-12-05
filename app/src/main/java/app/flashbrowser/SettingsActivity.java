package app.flashbrowser;

import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import android.widget.FrameLayout;

import androidx.preference.EditTextPreference;
import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

public class SettingsActivity extends AppCompatActivity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);
        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());
        int bar = Ui.attrColor(this, com.google.android.material.R.attr.colorSurfaceContainer);
        Ui.styleSystemBars(this, bar, Ui.attrColor(this, com.google.android.material.R.attr.colorSurface));
        View container = findViewById(R.id.settings_container);
        Ui.limitWidth(container, 720);
        if (savedInstanceState == null) {
            getSupportFragmentManager().beginTransaction()
                    .replace(R.id.settings_container, new SettingsFragment())
                    .commit();
        }
    }

    public static class SettingsFragment extends PreferenceFragmentCompat
            implements SharedPreferences.OnSharedPreferenceChangeListener {
        @Override
        public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
            setPreferencesFromResource(R.xml.preferences, rootKey);
            Preference dyn = findPreference("dynamic_color");
            if (dyn != null) dyn.setVisible(Build.VERSION.SDK_INT >= 31);
            Preference about = findPreference("about");
            if (about != null) {
                about.setSummary("Version " + BuildConfig.VERSION_NAME
                        + " · Adobe Flash Player 16.1.115 (bundled)");
            }
            Preference clear = findPreference("clear_data");
            if (clear != null) {
                clear.setOnPreferenceClickListener(p -> {
                    BrowserDialogs.clearBrowsingData(requireActivity(), null);
                    return true;
                });
            }
            EditTextPreference home = findPreference("home_url");
            if (home != null) {
                home.setSummaryProvider(p -> {
                    String s = ((EditTextPreference) p).getText();
                    return TextUtils.isEmpty(s) ? "New tab page" : s;
                });
            }
        }

        /** Material 3 (rounded) dialogs instead of the preference library's AppCompat ones. */
        @Override
        public void onDisplayPreferenceDialog(Preference p) {
            if (p instanceof ListPreference) {
                ListPreference lp = (ListPreference) p;
                new MaterialAlertDialogBuilder(requireContext())
                        .setTitle(lp.getTitle())
                        .setSingleChoiceItems(lp.getEntries(), lp.findIndexOfValue(lp.getValue()), (d, which) -> {
                            String v = lp.getEntryValues()[which].toString();
                            if (lp.callChangeListener(v)) lp.setValue(v);
                            d.dismiss();
                        })
                        .setNegativeButton("Cancel", null)
                        .show();
                return;
            }
            if (p instanceof EditTextPreference) {
                EditTextPreference ep = (EditTextPreference) p;
                TextInputLayout til = new TextInputLayout(requireContext(), null,
                        com.google.android.material.R.attr.textInputOutlinedStyle);
                TextInputEditText in = new TextInputEditText(til.getContext());
                in.setSingleLine(true);
                in.setText(ep.getText());
                in.setHint("https://…");
                til.addView(in);
                FrameLayout box = new FrameLayout(requireContext());
                int pad = Ui.dp(requireContext(), 24);
                box.setPadding(pad, Ui.dp(requireContext(), 8), pad, 0);
                box.addView(til);
                new MaterialAlertDialogBuilder(requireContext())
                        .setTitle(ep.getTitle())
                        .setMessage(ep.getDialogMessage())
                        .setView(box)
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("OK", (d, w) -> {
                            String v = in.getText() == null ? "" : in.getText().toString().trim();
                            if (!v.isEmpty()) v = UrlUtil.fixup(requireContext(), v);
                            if (ep.callChangeListener(v)) ep.setText(v);
                        })
                        .show();
                return;
            }
            super.onDisplayPreferenceDialog(p);
        }

        @Override
        public void onResume() {
            super.onResume();
            BrowserPrefs.get(requireContext()).registerOnSharedPreferenceChangeListener(this);
        }

        @Override
        public void onPause() {
            BrowserPrefs.get(requireContext()).unregisterOnSharedPreferenceChangeListener(this);
            super.onPause();
        }

        @Override
        public void onSharedPreferenceChanged(SharedPreferences sp, String key) {
            if ("theme".equals(key)) {
                BrowserPrefs.bumpUiStamp(requireContext());
                AppCompatDelegate.setDefaultNightMode(BrowserPrefs.nightMode(requireContext()));
            } else if ("dynamic_color".equals(key)) {
                BrowserPrefs.bumpUiStamp(requireContext());
                requireActivity().recreate();
            }
        }
    }
}
