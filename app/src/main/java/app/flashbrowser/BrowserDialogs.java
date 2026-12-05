package app.flashbrowser;

import android.app.Activity;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.widget.EditText;
import android.widget.Toast;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;

/** Dialogs shared by the browser, the bookmarks/history screens and settings. */
final class BrowserDialogs {
    private BrowserDialogs() {}

    /** Add or edit a bookmark. {@code onDone} runs on the UI thread after saving/deleting. */
    static void editBookmark(Activity a, String url, String title, boolean favorite, boolean exists,
                             Runnable onDone) {
        View v = LayoutInflater.from(a).inflate(R.layout.dialog_bookmark, null);
        EditText titleIn = v.findViewById(R.id.bm_title);
        EditText urlIn = v.findViewById(R.id.bm_url);
        MaterialSwitch fav = v.findViewById(R.id.bm_favorite);
        titleIn.setText(title);
        urlIn.setText(url);
        fav.setChecked(favorite);
        MaterialAlertDialogBuilder b = new MaterialAlertDialogBuilder(a)
                .setTitle(exists ? "Edit bookmark" : "Add bookmark")
                .setView(v)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", (d, w) -> {
                    String newUrl = urlIn.getText().toString().trim();
                    if (newUrl.isEmpty()) return;
                    String fixed = UrlUtil.fixup(a, newUrl);
                    String newTitle = titleIn.getText().toString().trim();
                    boolean f = fav.isChecked();
                    BrowserDb db = BrowserDb.get(a);
                    BrowserDb.query(() -> {
                        db.saveBookmark(exists ? url : null, fixed,
                                TextUtils.isEmpty(newTitle) ? UrlUtil.display(fixed) : newTitle, f);
                        return Boolean.TRUE;
                    }, r -> {
                        if (onDone != null) onDone.run();
                    });
                });
        if (exists) {
            b.setNeutralButton("Delete", (d, w) -> {
                BrowserDb db = BrowserDb.get(a);
                BrowserDb.query(() -> {
                    db.deleteBookmark(url);
                    return Boolean.TRUE;
                }, r -> {
                    if (onDone != null) onDone.run();
                });
            });
        }
        b.show();
    }

    /** Chrome-style "Clear browsing data". */
    static void clearBrowsingData(Activity a, Runnable onDone) {
        String[] items = {"Browsing history", "Cookies and site data", "Cached images and files"};
        boolean[] checked = {true, true, true};
        new MaterialAlertDialogBuilder(a)
                .setTitle("Clear browsing data")
                .setMultiChoiceItems(items, checked, (d, which, isChecked) -> checked[which] = isChecked)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Clear data", (d, w) -> {
                    if (checked[0]) BrowserDb.write(() -> BrowserDb.get(a).clearHistory());
                    if (checked[1]) {
                        CookieManager.getInstance().removeAllCookies(null);
                        CookieManager.getInstance().flush();
                        WebStorage.getInstance().deleteAllData();
                    }
                    if (checked[2]) {
                        WebView tmp = new WebView(a);
                        tmp.clearCache(true);
                        tmp.destroy();
                    }
                    Toast.makeText(a, "Browsing data cleared", Toast.LENGTH_SHORT).show();
                    if (onDone != null) onDone.run();
                })
                .show();
    }
}
