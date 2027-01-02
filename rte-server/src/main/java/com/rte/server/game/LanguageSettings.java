package com.rte.server.game;

import com.rte.server.Ctx;
import com.rte.server.py.*;

import javax.xml.parsers.SAXParser;
import javax.xml.parsers.SAXParserFactory;
import java.io.File;
import java.util.Map;

/**
 * Port of language_settings.py.
 * Parses assets/29oct2012/en_US.xml (mod overrides honoured via {@link ModFiles}) with a SAX parser
 * (javax.xml.parsers is available on Android). The result is parsed once and cached; the SAME map instance is
 * returned on each call (Python re-parses every call) -- callers must treat it as read-only.
 */
public final class LanguageSettings {
    private LanguageSettings() {}

    private static PyDict cached;
    private static String cachedPath;

    // py: language_settings.py:6 language_strings
    public static synchronized Object languageStrings() {
        String path = ModFiles.resolve("assets/29oct2012/en_US.xml");
        if (cached != null && path.equals(cachedPath)) return cached;
        cached = parse(new File(path));
        cachedPath = path;
        return cached;
    }

    /** Drop the cache (tests / after changing the game dir). */
    public static synchronized void reset() { cached = null; cachedPath = null; }

    // {text.attrib["key"]: text[0].text for pkg in root for text in pkg}
    static PyDict parse(File f) {
        final PyDict out = new PyDict();
        try {
            SAXParserFactory fac = SAXParserFactory.newInstance();
            fac.setNamespaceAware(false);
            SAXParser p = fac.newSAXParser();
            p.parse(f, new org.xml.sax.helpers.DefaultHandler() {
                int depth = 0;
                String key;           // key of current depth-2 element
                int childCount;       // number of child elements seen in current depth-2 element
                StringBuilder buf;    // text of first child (before its first sub element)
                boolean bufOpen;
                Object value;
                boolean haveValue;

                @Override public void startElement(String uri, String ln, String qn, org.xml.sax.Attributes a) {
                    depth++;
                    if (depth == 3) {
                        key = a.getValue("key");
                        childCount = 0;
                        haveValue = false;
                        value = null;
                        buf = null;
                        bufOpen = false;
                        if (key == null) throw new PyException("KeyError", "'key'");
                    } else if (depth == 4) {
                        childCount++;
                        if (childCount == 1) { buf = new StringBuilder(); bufOpen = true; }
                    } else if (depth > 4) {
                        // sub element inside first child ends its `.text`
                        if (bufOpen && childCount == 1) closeBuf();
                    }
                }
                void closeBuf() {
                    if (bufOpen) { bufOpen = false; value = buf.length() == 0 ? null : buf.toString(); haveValue = true; }
                }
                @Override public void characters(char[] ch, int s, int l) {
                    if (bufOpen && depth == 4) buf.append(ch, s, l);
                }
                @Override public void endElement(String uri, String ln, String qn) {
                    if (depth == 4 && childCount == 1 && bufOpen) closeBuf();
                    if (depth == 3) {
                        if (childCount == 0) throw PyException.indexError("child index out of range");
                        out.put(key, value);
                    }
                    depth--;
                }
            });
        } catch (PyException e) {
            throw e;
        } catch (Exception e) {
            throw new PyException("ParseError", String.valueOf(e));
        }
        return out;
    }
}
