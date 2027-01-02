package app.flashbrowser;

import org.json.JSONException;
import org.json.JSONObject;

/** A JavaScript value crossing the WebView <-> Flash bridge. Fields are read/written by JNI. */
public final class JsValue {
    public static final int UNDEFINED = 0;
    public static final int NULL = 1;
    public static final int BOOL = 2;
    public static final int INT = 3;
    public static final int DOUBLE = 4;
    public static final int STRING = 5;
    public static final int OBJECT = 6;
    public static final int ERROR = 7;

    public int type;
    public boolean b;
    public int i;
    public double d;
    public String s;
    public int objId;

    public JsValue() {}

    static JsValue error(String message) {
        JsValue v = new JsValue();
        v.type = ERROR;
        v.s = message;
        return v;
    }

    /** Decodes the {t: type, v: value} objects produced by flash_embed.js. */
    static JsValue fromJson(JSONObject o) throws JSONException {
        JsValue v = new JsValue();
        v.type = o.optInt("t", UNDEFINED);
        switch (v.type) {
            case BOOL: v.b = o.getBoolean("v"); break;
            case INT: v.i = o.getInt("v"); break;
            case DOUBLE: {
                Object raw = o.get("v");
                v.d = raw instanceof Number ? ((Number) raw).doubleValue()
                                            : Double.parseDouble(String.valueOf(raw));
                break;
            }
            case STRING:
            case ERROR: v.s = o.optString("v", ""); break;
            case OBJECT: v.objId = o.getInt("v"); break;
            default: break;
        }
        return v;
    }

    JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("t", type);
            switch (type) {
                case BOOL: o.put("v", b); break;
                case INT: o.put("v", i); break;
                case DOUBLE:
                    if (Double.isNaN(d) || Double.isInfinite(d)) o.put("v", String.valueOf(d));
                    else o.put("v", d);
                    break;
                case STRING:
                case ERROR: o.put("v", s); break;
                default: break;
            }
        } catch (JSONException ignored) {
        }
        return o;
    }
}
