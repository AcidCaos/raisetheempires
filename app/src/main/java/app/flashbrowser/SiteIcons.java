package app.flashbrowser;

import android.graphics.Bitmap;
import android.widget.ImageView;
import android.widget.TextView;

/** Shows a site's favicon, or its first letter while there is none (Chrome-style tiles). */
final class SiteIcons {
    private SiteIcons() {}

    static void bind(ImageView icon, TextView letter, String url, String title) {
        String host = UrlUtil.host(url);
        icon.setTag(host);
        BrowserDb db = BrowserDb.get(icon.getContext());
        Bitmap cached = db.cachedIcon(host);
        if (cached != null) {
            show(icon, letter, cached, url, title);
            return;
        }
        show(icon, letter, null, url, title);
        if (host.isEmpty()) return;
        BrowserDb.query(() -> db.icon(host), b -> {
            if (b != null && host.equals(icon.getTag())) show(icon, letter, b, url, title);
        });
    }

    private static void show(ImageView icon, TextView letter, Bitmap b, String url, String title) {
        icon.setImageTintList(null);
        if (b != null) {
            icon.setImageBitmap(b);
            icon.setVisibility(ImageView.VISIBLE);
            if (letter != null) letter.setVisibility(TextView.GONE);
        } else if (letter != null) {
            icon.setImageDrawable(null);
            icon.setVisibility(ImageView.GONE);
            letter.setText(UrlUtil.letter(title, url));
            letter.setVisibility(TextView.VISIBLE);
        } else {
            icon.setImageResource(R.drawable.ic_public);
            icon.setVisibility(ImageView.VISIBLE);
        }
    }
}
