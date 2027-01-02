package com.rte.shell;

import android.graphics.Typeface;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.rte.server.http.HttpServer;
import com.rte.server.py.Json;
import com.rte.server.py.Py;
import com.rte.server.py.PyDict;
import com.rte.server.py.PyList;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The save editor (what Raise The Empires' /save-editor page does), as a game-styled screen: resources, level and
 * ore, quests, backups and the raw save game. Every change makes a backup first; closing the editor after a change
 * reloads the game so it shows the edited save.
 */
final class SaveEditorPanel extends GamePanel {
    private static final String[][] RESOURCES = {
            {"coins", "Coins", "templates/img/Coins_96.png"},
            {"wood", "Wood", "templates/img/WoodStack_01_96.png"},
            {"oil", "Oil", "templates/img/Oil_96.png"},
            {"aluminum", "Aluminum", "templates/img/Aluminum_60.png"},
            {"copper", "Copper", "templates/img/Copper_60.png"},
            {"gold", "Gold", "templates/img/Gold_60.png"},
            {"iron", "Iron", "templates/img/Iron_60.png"},
            {"uranium", "Uranium", "templates/img/Uranium_60.png"},
    };
    private static final String[][] ORES = {
            {"3", "Aluminum", "templates/img/Aluminum_60.png"}, {"4", "Copper", "templates/img/Copper_60.png"},
            {"5", "Gold", "templates/img/Gold_60.png"}, {"6", "Iron", "templates/img/Iron_60.png"},
            {"7", "Uranium", "templates/img/Uranium_60.png"},
    };
    private static final long LEVEL_85_XP = 234454L;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final FrameLayout page;
    private PyDict data;
    private int tab;
    private boolean changed;
    private final String sid;

    SaveEditorPanel(GameActivity a) {
        super(a, "Save Editor", 0.94f, 0.94f, false);
        sid = a.localSid();
        content.addView(GameUi.tabs(c, new String[]{"Resources", "Level & ore", "Quests", "Backups", "Raw save"}, 0, i -> {
            tab = i;
            render();
        }), GameUi.margins(GameUi.lp(-1, -2), 0, 0, 0, GameUi.dp(c, 8)));
        page = new FrameLayout(c);
        content.addView(page, GameUi.lp(-1, 0, 1));
        setOnClosed(() -> {
            worker.shutdown();
            if (changed) a.reloadGame();
        });
    }

    @Override
    protected void onShown() {
        if (sid == null || a().server() == null) {
            showText("There is no save game yet. Start the game once, then open the save editor.");
            return;
        }
        load();
    }

    private GameActivity a() { return activity; }

    private void showText(String s) {
        page.removeAllViews();
        TextView t = GameUi.body(c, s);
        t.setGravity(Gravity.CENTER);
        page.addView(t, new FrameLayout.LayoutParams(-1, -1));
    }

    private void load() {
        showText("Loading the save game\u2026");
        worker.execute(() -> {
            try {
                PyDict d = a().server().withSession(sid, (s, session) -> com.rte.server.game.SaveEditor.editorData());
                a().ui.post(() -> { data = d; render(); });
            } catch (Exception e) {
                a().ui.post(() -> showText("Could not read the save game:\n" + e));
            }
        });
    }

    /** Runs one save-editor operation, then reloads the editor data. */
    private void op(PyDict body, String done) {
        worker.execute(() -> {
            try {
                PyDict d = a().server().withSession(sid, (s, session) -> {
                    HttpServer.runSaveEditorOp(body);
                    return com.rte.server.game.SaveEditor.editorData();
                });
                a().ui.post(() -> {
                    changed = true;
                    data = d;
                    render();
                    GameUi.success();
                    if (done != null) GamePanel.message(activity, "Done", done);
                });
            } catch (Exception e) {
                a().ui.post(() -> GamePanel.message(activity, "Not saved", String.valueOf(e.getMessage() != null ? e.getMessage() : e)));
            }
        });
    }

    // ------------------------------------------------------------------ pages

    private void render() {
        if (data == null) return;
        page.removeAllViews();
        if (!Boolean.TRUE.equals(data.get("valid")) && tab != 3 && tab != 4) {
            showText("Your save game is damaged (it is missing the player's level, coins or other basics).\n"
                    + "Restore a backup in Backups, or fix it in Raw save.");
            return;
        }
        switch (tab) {
            case 0: page.addView(scroll(resourcesPage())); break;
            case 1: page.addView(scroll(levelPage())); break;
            case 2: page.addView(questsPage(), new FrameLayout.LayoutParams(-1, -1)); break;
            case 3: page.addView(scroll(backupsPage())); break;
            default: page.addView(rawPage(), new FrameLayout.LayoutParams(-1, -1)); break;
        }
    }

    private ScrollView scroll(View v) {
        ScrollView sv = new ScrollView(c);
        sv.addView(v, new ViewGroup.LayoutParams(-1, -2));
        return sv;
    }

    private Object save(String... path) {
        Object o = data.get("savegame");
        for (String k : path) {
            if (!(o instanceof Map)) return null;
            o = ((Map<?, ?>) o).get(k);
        }
        return o;
    }

    private static String num(Object o) {
        if (o == null) return "-";
        try {
            return NumberFormat.getIntegerInstance(Locale.US).format(Py.asLong(o instanceof Double ? Math.round((Double) o) : o));
        } catch (RuntimeException e) {
            return String.valueOf(o);
        }
    }

    private View resourcesPage() {
        LinearLayout col = GameUi.column(c);
        LinearLayout ep = GameUi.card(c, false);
        ep.setGravity(Gravity.CENTER_VERTICAL);
        ep.addView(GameUi.icon(c, "templates/img/epoints.png", 34));
        TextView t = GameUi.text(c, "Empire Points: " + num(save("user_object", "userInfo", "player", "cash")), 15, GameUi.TEXT, true);
        ep.addView(t, GameUi.margins(GameUi.lp(0, -2, 1), GameUi.dp(c, 10), 0, 0, 0));
        ep.addView(GameUi.button(c, "+10,000", GameUi.Kind.GREEN,
                v -> op(Py.dict("op", "empire_points", "amount", 10000L), null)));
        col.addView(ep, GameUi.margins(GameUi.lp(-1, -2), 0, 0, 0, GameUi.dp(c, 8)));

        LinearLayout grid = GameUi.column(c);
        for (int i = 0; i < RESOURCES.length; i += 2) {
            LinearLayout r = GameUi.row(c);
            for (int j = i; j < Math.min(i + 2, RESOURCES.length); j++) {
                r.addView(resourceCard(RESOURCES[j]), GameUi.margins(GameUi.lp(0, -2, 1), GameUi.dp(c, 3), GameUi.dp(c, 3), GameUi.dp(c, 3), GameUi.dp(c, 3)));
            }
            grid.addView(r);
        }
        col.addView(grid);
        return col;
    }

    private View resourceCard(String[] res) {
        LinearLayout card = GameUi.card(c, false);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(GameUi.icon(c, res[2], 30));
        LinearLayout names = GameUi.column(c);
        names.addView(GameUi.label(c, res[1]));
        names.addView(GameUi.body(c, num(save("user_object", "userInfo", "world", "resources", res[0]))));
        card.addView(names, GameUi.margins(GameUi.lp(0, -2, 1), GameUi.dp(c, 8), 0, GameUi.dp(c, 4), 0));
        EditText in = GameUi.input(c, "100000", true);
        card.addView(in, GameUi.lp(GameUi.dp(c, 92), -2));
        TextView set = GameUi.button(c, "Set", GameUi.Kind.GREEN, v -> {
            long value = 100000L;
            try { if (in.getText().length() > 0) value = Long.parseLong(in.getText().toString()); } catch (NumberFormatException ignored) { }
            op(Py.dict("op", "patch", "path", "user_object/userInfo/world/resources/" + res[0], "value", value), null);
        });
        set.setMinWidth(GameUi.dp(c, 60));
        card.addView(set, GameUi.margins(GameUi.lp(-2, -2), GameUi.dp(c, 6), 0, 0, 0));
        return card;
    }

    private View levelPage() {
        LinearLayout col = GameUi.column(c);
        LinearLayout lv = GameUi.card(c, true);
        LinearLayout head = GameUi.row(c);
        head.addView(GameUi.icon(c, "templates/img/xp.png", 30));
        head.addView(GameUi.text(c, "Level " + num(save("user_object", "userInfo", "player", "level")) + "   XP "
                + num(save("user_object", "userInfo", "player", "xp")), 15, GameUi.TEXT, true), GameUi.margins(GameUi.lp(-2, -2), GameUi.dp(c, 8), 0, 0, 0));
        lv.addView(head);
        TextView hint = GameUi.text(c, "First set the level, then match the XP to it.", 12, GameUi.TEXT_DIM, false);
        lv.addView(hint, GameUi.margins(GameUi.lp(-2, -2), 0, GameUi.dp(c, 4), 0, GameUi.dp(c, 6)));
        LinearLayout quick = GameUi.row(c);
        quick.addView(GameUi.button(c, "Level 85", GameUi.Kind.ORANGE,
                v -> op(Py.dict("op", "patch", "path", "user_object/userInfo/player/level", "value", 85L), null)));
        quick.addView(GameUi.button(c, "Level 85 XP", GameUi.Kind.ORANGE,
                v -> op(Py.dict("op", "patch", "path", "user_object/userInfo/player/xp", "value", LEVEL_85_XP), null)),
                GameUi.margins(GameUi.lp(-2, -2), GameUi.dp(c, 8), 0, 0, 0));
        lv.addView(quick);
        LinearLayout custom = GameUi.row(c);
        EditText level = GameUi.input(c, "Level", true), xp = GameUi.input(c, "XP", true);
        custom.addView(level, GameUi.lp(GameUi.dp(c, 90), -2));
        custom.addView(GameUi.button(c, "Set level", GameUi.Kind.GREEN, v -> {
            Long n = parse(level);
            if (n != null) op(Py.dict("op", "patch", "path", "user_object/userInfo/player/level", "value", n), null);
        }), GameUi.margins(GameUi.lp(-2, -2), GameUi.dp(c, 6), 0, GameUi.dp(c, 16), 0));
        custom.addView(xp, GameUi.lp(GameUi.dp(c, 110), -2));
        custom.addView(GameUi.button(c, "Set XP", GameUi.Kind.GREEN, v -> {
            Long n = parse(xp);
            if (n != null) op(Py.dict("op", "patch", "path", "user_object/userInfo/player/xp", "value", n), null);
        }), GameUi.margins(GameUi.lp(-2, -2), GameUi.dp(c, 6), 0, 0, 0));
        lv.addView(custom, GameUi.margins(GameUi.lp(-1, -2), 0, GameUi.dp(c, 8), 0, 0));
        col.addView(lv, GameUi.margins(GameUi.lp(-1, -2), 0, 0, 0, GameUi.dp(c, 8)));

        LinearLayout ore = GameUi.card(c, true);
        ore.addView(GameUi.label(c, "Player ore (the rare resource your island produces)"));
        LinearLayout ores = GameUi.row(c);
        Object current = save("user_object", "userInfo", "player", "playerResourceType");
        for (String[] o : ORES) {
            boolean on = current != null && Py.str(current).equals(o[0]);
            TextView b = GameUi.button(c, o[1], on ? GameUi.Kind.ORANGE : GameUi.Kind.BLUE,
                    v -> op(Py.dict("op", "patch", "path", "user_object/userInfo/player/playerResourceType", "value", Long.parseLong(o[0])), null));
            b.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, null, null);
            ores.addView(b, GameUi.margins(GameUi.lp(0, -2, 1), GameUi.dp(c, 3), GameUi.dp(c, 6), GameUi.dp(c, 3), 0));
        }
        ore.addView(ores);
        col.addView(ore);
        return col;
    }

    private static Long parse(EditText e) {
        try {
            return Long.parseLong(e.getText().toString().trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private int questList;
    private String questFilter = "";

    private View questsPage() {
        LinearLayout col = GameUi.column(c);
        LinearLayout top = GameUi.row(c);
        top.addView(GameUi.tabs(c, new String[]{"Unlock new", "Complete", "Remove current", "Remove completed"}, questList, i -> {
            questList = i;
            render();
        }), GameUi.lp(0, -2, 1));
        col.addView(top);
        EditText filter = GameUi.input(c, "Search quests (name or code)", false);
        filter.setText(questFilter);
        col.addView(filter, GameUi.margins(GameUi.lp(-1, -2), 0, GameUi.dp(c, 6), 0, GameUi.dp(c, 6)));
        LinearLayout list = GameUi.column(c);
        ScrollView sv = new ScrollView(c);
        sv.addView(list, new ViewGroup.LayoutParams(-1, -2));
        col.addView(sv, GameUi.lp(-1, 0, 1));
        Runnable fill = () -> fillQuests(list);
        filter.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int st, int co, int af) { }
            public void onTextChanged(CharSequence s, int st, int be, int co) { }
            public void afterTextChanged(Editable s) { questFilter = s.toString(); fill.run(); }
        });
        fill.run();
        return col;
    }

    private void fillQuests(LinearLayout list) {
        list.removeAllViews();
        String key = questList == 0 ? "quest_names" : questList == 3 ? "complete_quest_names" : "incomplete_quest_names";
        String op = questList == 0 ? "unlock_quest" : questList == 1 ? "complete_quest" : "remove_quest";
        String action = questList == 0 ? "Unlock" : questList == 1 ? "Complete" : "Remove";
        GameUi.Kind kind = questList == 0 ? GameUi.Kind.GREEN : questList == 1 ? GameUi.Kind.ORANGE : GameUi.Kind.RED;
        Object quests = data.get(key);
        if (!(quests instanceof Map)) return;
        String f = questFilter.trim().toLowerCase(Locale.ROOT);
        int shown = 0, total = 0;
        for (Map.Entry<?, ?> e : ((Map<?, ?>) quests).entrySet()) {
            String code = Py.str(e.getKey()), title = Py.str(e.getValue());
            if (!f.isEmpty() && !code.toLowerCase(Locale.ROOT).contains(f) && !title.toLowerCase(Locale.ROOT).contains(f)) continue;
            total++;
            if (shown >= 120) continue; // long lists: search to narrow them down
            shown++;
            LinearLayout r = GameUi.card(c, false);
            r.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout names = GameUi.column(c);
            names.addView(GameUi.text(c, title, 14, GameUi.TEXT, true));
            names.addView(GameUi.text(c, code, 11, GameUi.TEXT_DIM, false));
            r.addView(names, GameUi.lp(0, -2, 1));
            TextView b = GameUi.button(c, action, kind, v -> op(Py.dict("op", op, "quest", code), null));
            b.setMinHeight(GameUi.dp(c, 38));
            r.addView(b);
            list.addView(r, GameUi.margins(GameUi.lp(-1, -2), 0, GameUi.dp(c, 2), 0, GameUi.dp(c, 2)));
        }
        if (total == 0) list.addView(GameUi.body(c, "No quests here."));
        else if (total > shown) list.addView(GameUi.text(c, (total - shown) + " more \u2014 type in the search box to find one.", 12, GameUi.TEXT_DIM, false));
    }

    private View backupsPage() {
        LinearLayout col = GameUi.column(c);
        Object backups = data.get("backups");
        List<Object> list = backups instanceof List ? new ArrayList<>((List<?>) backups) : new ArrayList<>();
        TextView head = GameUi.body(c, list.isEmpty() ? "No backups yet. Every change in the editor (and every level-up) makes one."
                : "Newest first. Restoring also makes a backup of the save you have now.");
        col.addView(head, GameUi.margins(GameUi.lp(-1, -2), 0, 0, 0, GameUi.dp(c, 6)));
        for (int i = 0; i < list.size(); i++) {
            final int idx = i;
            LinearLayout r = GameUi.card(c, false);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.addView(GameUi.text(c, Py.str(list.get(i)), 13, GameUi.TEXT, false), GameUi.lp(0, -2, 1));
            r.addView(GameUi.button(c, "Restore", GameUi.Kind.ORANGE, v -> GamePanel.confirm(activity, "Restore backup",
                    "Go back to this save?\n" + list.get(idx), "Restore", () -> op(Py.dict("op", "restore", "index", (long) idx), "The backup is restored."))));
            col.addView(r, GameUi.margins(GameUi.lp(-1, -2), 0, GameUi.dp(c, 2), 0, GameUi.dp(c, 2)));
        }
        return col;
    }

    private View rawPage() {
        LinearLayout col = GameUi.column(c);
        TextView warn = GameUi.text(c, "Advanced: the whole save game. A mistake can break it (a backup is made first).", 12, GameUi.TEXT_DIM, false);
        col.addView(warn);
        EditText json = new EditText(c);
        json.setTypeface(Typeface.MONOSPACE);
        json.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        json.setTextColor(GameUi.TEXT);
        json.setGravity(Gravity.TOP | Gravity.START);
        json.setHorizontallyScrolling(true);
        json.setBackground(GameUi.gradient(0xFF07111F, 0xFF0B1A2E, GameUi.dp(c, 8), GameUi.dp(c, 1), GameUi.GOLD_DARK));
        json.setPadding(GameUi.dp(c, 8), GameUi.dp(c, 6), GameUi.dp(c, 8), GameUi.dp(c, 6));
        json.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI | android.view.inputmethod.EditorInfo.IME_FLAG_NO_FULLSCREEN);
        json.setText(pretty(data.get("savegame"), 0, new StringBuilder()).toString());
        HorizontalScrollView hs = new HorizontalScrollView(c);
        hs.setFillViewport(true);
        hs.addView(json, new ViewGroup.LayoutParams(-2, -1));
        col.addView(hs, GameUi.margins(GameUi.lp(-1, 0, 1), 0, GameUi.dp(c, 4), 0, GameUi.dp(c, 6)));
        LinearLayout r = GameUi.row(c);
        EditText message = GameUi.input(c, "What did you change?", false);
        r.addView(message, GameUi.lp(0, -2, 1));
        r.addView(GameUi.button(c, "Save changes", GameUi.Kind.GREEN, v -> {
            Object parsed;
            try {
                parsed = Json.parse(json.getText().toString());
            } catch (RuntimeException e) {
                GamePanel.message(activity, "Not saved", "That is not valid JSON:\n" + e.getMessage());
                return;
            }
            op(Py.dict("op", "save", "savegame", parsed, "message", message.getText().toString()), "The save game is saved.");
        }), GameUi.margins(GameUi.lp(-2, -2), GameUi.dp(c, 8), 0, 0, 0));
        col.addView(r);
        return col;
    }

    /** json.dumps(o, indent=2) */
    static StringBuilder pretty(Object o, int indent, StringBuilder sb) {
        if (o instanceof Map && !((Map<?, ?>) o).isEmpty()) {
            sb.append("{\n");
            int i = 0, n = ((Map<?, ?>) o).size();
            for (Map.Entry<?, ?> e : ((Map<?, ?>) o).entrySet()) {
                pad(sb, indent + 2);
                Json.writeString(Py.str(e.getKey()), sb);
                sb.append(": ");
                pretty(e.getValue(), indent + 2, sb);
                if (++i < n) sb.append(',');
                sb.append('\n');
            }
            pad(sb, indent);
            return sb.append('}');
        }
        if (o instanceof List && !((List<?>) o).isEmpty()) {
            List<?> l = (List<?>) o;
            sb.append("[\n");
            for (int i = 0; i < l.size(); i++) {
                pad(sb, indent + 2);
                pretty(l.get(i), indent + 2, sb);
                if (i + 1 < l.size()) sb.append(',');
                sb.append('\n');
            }
            pad(sb, indent);
            return sb.append(']');
        }
        return sb.append(Json.dump(o instanceof PyList || o instanceof PyDict ? o : o));
    }

    private static void pad(StringBuilder sb, int n) {
        for (int i = 0; i < n; i++) sb.append(' ');
    }
}
