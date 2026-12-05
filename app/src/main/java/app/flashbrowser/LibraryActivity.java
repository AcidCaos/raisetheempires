package app.flashbrowser;

import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.text.format.DateUtils;
import android.view.LayoutInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.PopupMenu;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/** Bookmarks (with a Favorites filter) or History, Chrome-style. */
public class LibraryActivity extends AppCompatActivity {
    static final String EXTRA_MODE = "mode";
    static final String MODE_HISTORY = "history";
    static final String MODE_BOOKMARKS = "bookmarks";

    private boolean history;
    private boolean favoritesOnly;
    private String filter = "";
    private final Adapter adapter = new Adapter();
    private TextView empty;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_library);
        history = MODE_HISTORY.equals(getIntent().getStringExtra(EXTRA_MODE));
        favoritesOnly = !history && getIntent().getBooleanExtra("favorites", false);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setTitle(history ? "History" : "Bookmarks");
        toolbar.setNavigationOnClickListener(v -> finish());
        if (history) {
            MenuItem clear = toolbar.getMenu().add("Clear browsing data");
            clear.setIcon(R.drawable.ic_delete);
            clear.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
            clear.setOnMenuItemClickListener(i -> {
                BrowserDialogs.clearBrowsingData(this, this::reload);
                return true;
            });
        }
        Ui.styleSystemBars(this, Ui.attrColor(this, com.google.android.material.R.attr.colorSurfaceContainer),
                Ui.attrColor(this, com.google.android.material.R.attr.colorSurface));
        Ui.limitWidth(findViewById(R.id.library_column), 840);

        EditText search = findViewById(R.id.search);
        search.setHint(history ? "Search history" : "Search bookmarks");
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                filter = s.toString().trim();
                reload();
            }
        });

        ChipGroup filters = findViewById(R.id.filters);
        if (!history) {
            filters.setVisibility(View.VISIBLE);
            filters.check(favoritesOnly ? R.id.chip_favorites : R.id.chip_all);
            filters.setOnCheckedStateChangeListener((g, ids) -> {
                favoritesOnly = ids.contains(R.id.chip_favorites);
                reload();
            });
            ExtendedFloatingActionButton fab = findViewById(R.id.fab);
            fab.setVisibility(View.VISIBLE);
            fab.setText("Add bookmark");
            fab.setIconResource(R.drawable.ic_add);
            fab.setOnClickListener(v -> BrowserDialogs.editBookmark(this, "", "", favoritesOnly,
                    false, this::reload));
        }

        empty = findViewById(R.id.empty);
        RecyclerView list = findViewById(R.id.list);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setAdapter(adapter);
        reload();
    }

    private void reload() {
        BrowserDb db = BrowserDb.get(this);
        final String f = filter;
        final boolean fav = favoritesOnly;
        BrowserDb.query(() -> history ? db.history(f, 1000) : db.bookmarks(f, fav), entries -> {
            if (isFinishing()) return;
            List<Object> items = new ArrayList<>();
            if (entries != null) {
                String lastHeader = null;
                for (BrowserDb.Entry e : entries) {
                    if (history) {
                        String h = dayHeader(e.time);
                        if (!h.equals(lastHeader)) {
                            items.add(h);
                            lastHeader = h;
                        }
                    }
                    items.add(e);
                }
            }
            adapter.items = items;
            adapter.notifyDataSetChanged();
            boolean none = items.isEmpty();
            empty.setVisibility(none ? View.VISIBLE : View.GONE);
            empty.setText(!filter.isEmpty() ? "No matches"
                    : history ? "Pages you visit will appear here"
                    : fav ? "No favorites yet.\nFavorites appear as tiles on the new tab page."
                    : "No bookmarks yet.\nUse ☆ in the browser menu to bookmark a page.");
        });
    }

    private String dayHeader(long time) {
        if (DateUtils.isToday(time)) return "Today";
        Calendar y = Calendar.getInstance();
        y.add(Calendar.DAY_OF_YEAR, -1);
        Calendar t = Calendar.getInstance();
        t.setTimeInMillis(time);
        if (y.get(Calendar.YEAR) == t.get(Calendar.YEAR)
                && y.get(Calendar.DAY_OF_YEAR) == t.get(Calendar.DAY_OF_YEAR)) {
            return "Yesterday";
        }
        return DateUtils.formatDateTime(this, time, DateUtils.FORMAT_SHOW_DATE
                | DateUtils.FORMAT_SHOW_WEEKDAY | DateUtils.FORMAT_SHOW_YEAR);
    }

    private void open(String url, boolean newTab) {
        Intent i = new Intent(this, BrowserActivity.class)
                .putExtra(BrowserActivity.EXTRA_URL, url)
                .putExtra(BrowserActivity.EXTRA_NEW_TAB, newTab)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(i);
        finish();
    }

    private void showBookmarkMenu(View anchor, BrowserDb.Entry e) {
        PopupMenu pm = new PopupMenu(this, anchor);
        pm.getMenu().add(0, 1, 0, "Open in new tab");
        pm.getMenu().add(0, 2, 0, "Edit");
        pm.getMenu().add(0, 3, 0, e.favorite ? "Remove from favorites" : "Add to favorites");
        pm.getMenu().add(0, 4, 0, "Delete");
        pm.setOnMenuItemClickListener(item -> {
            BrowserDb db = BrowserDb.get(this);
            switch (item.getItemId()) {
                case 1: open(e.url, true); break;
                case 2: BrowserDialogs.editBookmark(this, e.url, e.title, e.favorite, true, this::reload); break;
                case 3: BrowserDb.query(() -> { db.setFavorite(e.url, !e.favorite); return 0; }, r -> reload()); break;
                case 4: BrowserDb.query(() -> { db.deleteBookmark(e.url); return 0; }, r -> reload()); break;
            }
            return true;
        });
        pm.show();
    }

    private final class Adapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        List<Object> items = new ArrayList<>();

        @Override
        public int getItemViewType(int position) {
            return items.get(position) instanceof String ? 0 : 1;
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            LayoutInflater inf = LayoutInflater.from(parent.getContext());
            View v = inf.inflate(type == 0 ? R.layout.item_header : R.layout.item_row, parent, false);
            return new RecyclerView.ViewHolder(v) {};
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder h, int position) {
            Object o = items.get(position);
            if (o instanceof String) {
                ((TextView) h.itemView).setText((String) o);
                return;
            }
            BrowserDb.Entry e = (BrowserDb.Entry) o;
            View v = h.itemView;
            ImageView icon = v.findViewById(R.id.icon);
            TextView letter = v.findViewById(R.id.letter);
            SiteIcons.bind(icon, letter, e.url, e.title);
            ((TextView) v.findViewById(R.id.title)).setText(UrlUtil.titleOr(e.title, e.url));
            String sub = UrlUtil.display(e.url);
            if (history) sub = DateFormat.getTimeFormat(LibraryActivity.this).format(e.time) + " · " + UrlUtil.host(e.url);
            else if (e.favorite) sub = "★ " + sub;
            ((TextView) v.findViewById(R.id.subtitle)).setText(sub);
            v.setOnClickListener(x -> open(e.url, false));
            v.setOnLongClickListener(x -> {
                open(e.url, true);
                return true;
            });
            ImageButton action = v.findViewById(R.id.action);
            if (history) {
                action.setImageResource(R.drawable.ic_close);
                action.setContentDescription("Remove from history");
                action.setOnClickListener(x -> {
                    BrowserDb db = BrowserDb.get(LibraryActivity.this);
                    BrowserDb.query(() -> { db.deleteHistory(e.id); return 0; }, r -> reload());
                });
            } else {
                action.setImageResource(R.drawable.ic_more_vert);
                action.setOnClickListener(x -> showBookmarkMenu(x, e));
            }
        }
    }
}
