// ANP typeface / paint / canvas interfaces.
//
// Flash 11+ (OpenGL drawing model) still uses these for *device text*: it creates paints and
// typefaces, asks for font metrics / text widths and the font *file path* (it rasterizes the
// font file itself). Returning NULL/garbage here corrupts Flash's text layout and heap, so
// this is a small, self-consistent native implementation:
//  - typefaces map family names to real files in /system/fonts,
//  - paints keep every property,
//  - text metrics/widths and glyph drawing (drawText/drawPosText/drawLine) go through Android's
//    own text engine (AnpText.java: Paint/Canvas on a scratch Bitmap copied in and out of the
//    ANP bitmap), so editable TextFields render and their caret lines up,
//  - canvases support save/restore/translate/clip and solid fills (drawColor/Rect/Paint).
#include "host.h"

#include <android/bitmap.h>

#include <math.h>
#include <string.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <string>
#include <vector>

struct ANPTypeface {
  std::atomic<int32_t> refs{1};
  std::string family;
  ANPTypefaceStyle style = 0;
  std::string path;  // font file, resolved on first use
  bool resolved = false;
};

struct ANPPaint {
  ANPPaintFlags flags = 0;
  ANPColor color = 0xFF000000;
  ANPPaintStyle style = kFill_ANPPaintStyle;
  float strokeWidth = 0, strokeMiter = 4;
  ANPPaintCap cap = kButt_ANPPaintCap;
  ANPPaintJoin join = kMiter_ANPPaintJoin;
  ANPTextEncoding encoding = kUTF8_ANPTextEncoding;
  ANPPaintAlign align = kLeft_ANPPaintAlign;
  float textSize = 12, scaleX = 1, skewX = 0;
  ANPTypeface* typeface = nullptr;
};

struct ANPCanvas {
  struct State {
    float tx = 0, ty = 0;
    ANPRectF clip;
  };
  ANPBitmap bitmap{};
  std::vector<State> stack;
  bool darkRect = false;  // a dark fill was drawn (text selection highlight)
};

namespace fh {
namespace {

template <int N>
void LogOnce(const char* what) {
  static std::atomic<bool> done{false};
  if (!done.exchange(true)) LOGW("ANP graphics: %s not implemented (ignored)", what);
}

// ------------------------------------------------------------------ fonts on disk --------
bool Exists(const char* p) { return access(p, R_OK) == 0; }

std::string FontFile(const std::string& family, ANPTypefaceStyle style) {
  bool bold = style & kBold_ANPTypefaceStyle, italic = style & kItalic_ANPTypefaceStyle;
  std::string f = family;
  std::transform(f.begin(), f.end(), f.begin(), ::tolower);
  std::vector<std::string> candidates;
  if (f.find("mono") != std::string::npos || f.find("courier") != std::string::npos ||
      f == "_typewriter") {
    candidates = {"/system/fonts/DroidSansMono.ttf", "/system/fonts/CutiveMono.ttf"};
  } else if (f.find("serif") != std::string::npos && f.find("sans") == std::string::npos ||
             f.find("times") != std::string::npos || f == "_serif" || f.find("georgia") != std::string::npos) {
    const char* s = bold && italic ? "NotoSerif-BoldItalic.ttf"
                    : bold         ? "NotoSerif-Bold.ttf"
                    : italic       ? "NotoSerif-Italic.ttf"
                                   : "NotoSerif-Regular.ttf";
    candidates = {std::string("/system/fonts/") + s, "/system/fonts/NotoSerif-Regular.ttf"};
  }
  const char* r = bold && italic ? "Roboto-BoldItalic.ttf"
                  : bold         ? "Roboto-Bold.ttf"
                  : italic       ? "Roboto-Italic.ttf"
                                 : "Roboto-Regular.ttf";
  candidates.push_back(std::string("/system/fonts/") + r);
  candidates.push_back("/system/fonts/Roboto-Regular.ttf");
  candidates.push_back("/system/fonts/RobotoStatic-Regular.ttf");
  candidates.push_back("/system/fonts/DroidSans.ttf");
  for (auto& c : candidates)
    if (Exists(c.c_str())) return c;
  return std::string();
}

// ------------------------------------------------------------------ typeface -------------
ANPTypeface* tf_createFromName(const char name[], ANPTypefaceStyle style) {
  auto* t = new ANPTypeface();
  t->family = name ? name : "";
  t->style = style;
  return t;
}
ANPTypeface* tf_createFromTypeface(const ANPTypeface* family, ANPTypefaceStyle style) {
  auto* t = new ANPTypeface();
  t->family = family ? family->family : "";
  t->style = style;
  return t;
}
int32_t tf_getRefCount(const ANPTypeface* t) { return t ? t->refs.load() : 0; }
void tf_ref(ANPTypeface* t) {
  if (t) ++t->refs;
}
void tf_unref(ANPTypeface* t) {
  if (t && --t->refs == 0) delete t;
}
ANPTypefaceStyle tf_getStyle(const ANPTypeface* t) { return t ? t->style : 0; }
const std::string& TfPath(const ANPTypeface* tc) {
  static const std::string kDefault = FontFile("", 0);
  auto* t = const_cast<ANPTypeface*>(tc);
  if (!t) return kDefault;
  if (!t->resolved) {
    t->path = FontFile(t->family, t->style);
    t->resolved = true;
  }
  return t->path;
}

int32_t tf_getFontPath(const ANPTypeface* t, char path[], int32_t length, int32_t* index) {
  std::string f = TfPath(t);
  if (f.empty()) return 0;
  if (path && length > 0) memcpy(path, f.data(), std::min<size_t>(f.size(), static_cast<size_t>(length)));
  if (index) *index = 0;
  return static_cast<int32_t>(f.size());
}
const char* tf_getFontDirectoryPath() { return "/system/fonts/"; }

// ------------------------------------------------------------------ paint ----------------
ANPPaint* p_new() { return new ANPPaint(); }
void p_delete(ANPPaint* p) {
  if (!p) return;
  tf_unref(p->typeface);
  delete p;
}
ANPPaintFlags p_getFlags(const ANPPaint* p) { return p ? p->flags : 0; }
void p_setFlags(ANPPaint* p, ANPPaintFlags f) { if (p) p->flags = f; }
ANPColor p_getColor(const ANPPaint* p) { return p ? p->color : 0; }
void p_setColor(ANPPaint* p, ANPColor c) { if (p) p->color = c; }
ANPPaintStyle p_getStyle(const ANPPaint* p) { return p ? p->style : 0; }
void p_setStyle(ANPPaint* p, ANPPaintStyle s) { if (p) p->style = s; }
float p_getStrokeWidth(const ANPPaint* p) { return p ? p->strokeWidth : 0; }
float p_getStrokeMiter(const ANPPaint* p) { return p ? p->strokeMiter : 0; }
ANPPaintCap p_getStrokeCap(const ANPPaint* p) { return p ? p->cap : 0; }
ANPPaintJoin p_getStrokeJoin(const ANPPaint* p) { return p ? p->join : 0; }
void p_setStrokeWidth(ANPPaint* p, float v) { if (p) p->strokeWidth = v; }
void p_setStrokeMiter(ANPPaint* p, float v) { if (p) p->strokeMiter = v; }
void p_setStrokeCap(ANPPaint* p, ANPPaintCap v) { if (p) p->cap = v; }
void p_setStrokeJoin(ANPPaint* p, ANPPaintJoin v) { if (p) p->join = v; }
ANPTextEncoding p_getTextEncoding(const ANPPaint* p) { return p ? p->encoding : 0; }
ANPPaintAlign p_getTextAlign(const ANPPaint* p) { return p ? p->align : 0; }
float p_getTextSize(const ANPPaint* p) { return p ? p->textSize : 0; }
float p_getTextScaleX(const ANPPaint* p) { return p ? p->scaleX : 1; }
float p_getTextSkewX(const ANPPaint* p) { return p ? p->skewX : 0; }
void p_setTextEncoding(ANPPaint* p, ANPTextEncoding v) { if (p) p->encoding = v; }
void p_setTextAlign(ANPPaint* p, ANPPaintAlign v) { if (p) p->align = v; }
void p_setTextSize(ANPPaint* p, float v) { if (p) p->textSize = v; }
void p_setTextScaleX(ANPPaint* p, float v) { if (p) p->scaleX = v; }
void p_setTextSkewX(ANPPaint* p, float v) { if (p) p->skewX = v; }
ANPTypeface* p_getTypeface(const ANPPaint* p) { return p ? p->typeface : nullptr; }
void p_setTypeface(ANPPaint* p, ANPTypeface* t) {
  if (!p || p->typeface == t) return;
  tf_ref(t);
  tf_unref(p->typeface);
  p->typeface = t;
}

// Number of characters in the text for the paint's encoding.
int32_t CountChars(const ANPPaint* p, const void* text, uint32_t byteLength) {
  if (!text) return 0;
  if (p && p->encoding == kUTF16_ANPTextEncoding) return static_cast<int32_t>(byteLength / 2);
  const auto* s = static_cast<const uint8_t*>(text);
  int32_t n = 0;
  for (uint32_t i = 0; i < byteLength; ++i)
    if ((s[i] & 0xC0) != 0x80) ++n;
  return n;
}

float CharWidth(const ANPPaint* p) { return p->textSize * 0.55f * p->scaleX; }

// ------------------------------------------------------------------ Java text engine -----
struct TextJni {
  jclass cls = nullptr;
  jmethodID measure, widths, metrics, bitmap, drawText, drawPosText, drawLine;
  bool ok = false;
  bool Init(JNIEnv* env) {
    if (cls) return ok;
    cls = java::AnpTextClass();
    if (!cls || !env) return ok = false;
    measure = env->GetStaticMethodID(cls, "measure", "(Ljava/lang/String;Ljava/lang/String;IFFFI[F)F");
    widths = env->GetStaticMethodID(cls, "widths", "(Ljava/lang/String;Ljava/lang/String;IFFFI[F)I");
    metrics = env->GetStaticMethodID(cls, "metrics", "(Ljava/lang/String;IFFI[F)F");
    bitmap = env->GetStaticMethodID(cls, "bitmap", "(IIZ)Landroid/graphics/Bitmap;");
    drawText = env->GetStaticMethodID(cls, "drawText",
        "(Landroid/graphics/Bitmap;Ljava/lang/String;FFLjava/lang/String;IFFFIIIFI)V");
    drawPosText = env->GetStaticMethodID(cls, "drawPosText",
        "(Landroid/graphics/Bitmap;Ljava/lang/String;[FLjava/lang/String;IFFFIIIF)V");
    drawLine = env->GetStaticMethodID(cls, "drawLine", "(Landroid/graphics/Bitmap;FFFFIIFI)V");
    ok = !CheckAndClearException(env, "AnpText init") && measure && widths && metrics && bitmap &&
         drawText && drawPosText && drawLine;
    if (!ok) LOGE("AnpText JNI unavailable: device text will not render");
    return ok;
  }
} g_tj;

// ANP text (UTF-8 or UTF-16) -> UTF-16 units.
std::u16string ToU16(const ANPPaint* p, const void* text, uint32_t byteLength) {
  std::u16string out;
  if (!text) return out;
  if (p && p->encoding == kUTF16_ANPTextEncoding) {
    out.assign(static_cast<const char16_t*>(text), byteLength / 2);
    return out;
  }
  if (p && p->encoding != kUTF8_ANPTextEncoding) LogOnce<20>("text encoding (glyph ids)");
  const auto* s = static_cast<const uint8_t*>(text);
  for (uint32_t i = 0; i < byteLength;) {
    uint32_t c = s[i], n = 1;
    if (c >= 0xF0 && i + 3 < byteLength) { c = ((c & 7) << 18) | ((s[i+1] & 63) << 12) | ((s[i+2] & 63) << 6) | (s[i+3] & 63); n = 4; }
    else if (c >= 0xE0 && i + 2 < byteLength) { c = ((c & 15) << 12) | ((s[i+1] & 63) << 6) | (s[i+2] & 63); n = 3; }
    else if (c >= 0xC0 && i + 1 < byteLength) { c = ((c & 31) << 6) | (s[i+1] & 63); n = 2; }
    i += n;
    if (c >= 0x10000) {
      c -= 0x10000;
      out.push_back(static_cast<char16_t>(0xD800 + (c >> 10)));
      out.push_back(static_cast<char16_t>(0xDC00 + (c & 0x3FF)));
    } else {
      out.push_back(static_cast<char16_t>(c));
    }
  }
  return out;
}

// Local refs for one call: the text and the paint's font file.
struct JArgs {
  JNIEnv* env;
  jstring text = nullptr, path = nullptr;
  JArgs(JNIEnv* e, const ANPPaint* p, const std::u16string& t) : env(e) {
    text = env->NewString(reinterpret_cast<const jchar*>(t.data()), static_cast<jsize>(t.size()));
    path = env->NewStringUTF(TfPath(p ? p->typeface : nullptr).c_str());
  }
  ~JArgs() {
    if (text) env->DeleteLocalRef(text);
    if (path) env->DeleteLocalRef(path);
  }
};

int TfStyle(const ANPPaint* p) { return p && p->typeface ? p->typeface->style : 0; }

float p_measureText(ANPPaint* p, const void* text, uint32_t byteLength, ANPRectF* bounds) {
  if (!p) return 0;
  JNIEnv* env = GetEnv();
  std::u16string t = ToU16(p, text, byteLength);
  if (g_tj.Init(env)) {
    JArgs a(env, p, t);
    jfloatArray out = env->NewFloatArray(4);
    float w = env->CallStaticFloatMethod(g_tj.cls, g_tj.measure, a.text, a.path, TfStyle(p),
                                         p->textSize, p->scaleX, p->skewX,
                                         static_cast<jint>(p->flags), out);
    if (!CheckAndClearException(env, "AnpText.measure")) {
      if (bounds) {
        float b[4];
        env->GetFloatArrayRegion(out, 0, 4, b);
        *bounds = ANPRectF{b[0], b[1], b[2], b[3]};
      }
      env->DeleteLocalRef(out);
      return w;
    }
    env->DeleteLocalRef(out);
  }
  float w = CharWidth(p) * static_cast<float>(t.size());
  if (bounds) *bounds = ANPRectF{0, -0.928f * p->textSize, w, 0.244f * p->textSize};
  return w;
}

int p_getTextWidths(ANPPaint* p, const void* text, uint32_t byteLength, float widths[],
                    ANPRectF bounds[]) {
  if (!p) return 0;
  JNIEnv* env = GetEnv();
  std::u16string t = ToU16(p, text, byteLength);
  int n = static_cast<int>(t.size());
  std::vector<float> w(n, CharWidth(p));
  if (n > 0 && g_tj.Init(env)) {
    JArgs a(env, p, t);
    jfloatArray out = env->NewFloatArray(n);
    jint got = env->CallStaticIntMethod(g_tj.cls, g_tj.widths, a.text, a.path, TfStyle(p),
                                        p->textSize, p->scaleX, p->skewX,
                                        static_cast<jint>(p->flags), out);
    if (!CheckAndClearException(env, "AnpText.widths") && got > 0) {
      env->GetFloatArrayRegion(out, 0, std::min<jint>(got, n), w.data());
    }
    env->DeleteLocalRef(out);
  }
  for (int i = 0; i < n; ++i) {
    if (widths) widths[i] = w[i];
    if (bounds) bounds[i] = ANPRectF{0, -0.928f * p->textSize, w[i], 0.244f * p->textSize};
  }
  return n;
}

float p_getFontMetrics(ANPPaint* p, ANPFontMetrics* m) {
  float s = p ? p->textSize : 12;
  JNIEnv* env = GetEnv();
  if (p && g_tj.Init(env)) {
    jstring path = env->NewStringUTF(TfPath(p->typeface).c_str());
    jfloatArray out = env->NewFloatArray(5);
    float spacing = env->CallStaticFloatMethod(g_tj.cls, g_tj.metrics, path, TfStyle(p), s,
                                               p->scaleX, static_cast<jint>(p->flags), out);
    bool bad = CheckAndClearException(env, "AnpText.metrics");
    float v[5];
    if (!bad) env->GetFloatArrayRegion(out, 0, 5, v);
    env->DeleteLocalRef(out);
    env->DeleteLocalRef(path);
    if (!bad) {
      // ANPFontMetrics: top, ascent, descent, bottom, leading
      if (m) *m = ANPFontMetrics{v[0], v[1], v[2], v[3], v[4]};
      return spacing;
    }
  }
  ANPFontMetrics fm{-1.056f * s, -0.928f * s, 0.244f * s, 0.271f * s, 0.0f};  // Roboto
  if (m) *m = fm;
  return fm.fDescent - fm.fAscent + fm.fLeading;
}

// ------------------------------------------------------------------ canvas ---------------
ANPCanvas* c_new(const ANPBitmap* bm) {
  auto* c = new ANPCanvas();
  if (bm) c->bitmap = *bm;
  ANPCanvas::State st;
  st.clip = ANPRectF{0, 0, static_cast<float>(c->bitmap.width), static_cast<float>(c->bitmap.height)};
  c->stack.push_back(st);
  return c;
}
void c_delete(ANPCanvas* c) { delete c; }
void c_save(ANPCanvas* c) {
  if (c) c->stack.push_back(c->stack.back());
}
void c_restore(ANPCanvas* c) {
  if (c && c->stack.size() > 1) c->stack.pop_back();
}
void c_translate(ANPCanvas* c, float tx, float ty) {
  if (!c) return;
  c->stack.back().tx += tx;
  c->stack.back().ty += ty;
}
void c_scale(ANPCanvas*, float, float) { LogOnce<1>("canvas scale"); }
void c_rotate(ANPCanvas*, float) { LogOnce<2>("canvas rotate"); }
void c_skew(ANPCanvas*, float, float) { LogOnce<3>("canvas skew"); }
void c_concat(ANPCanvas*, const ANPMatrix*) { LogOnce<4>("canvas concat"); }
void c_clipRect(ANPCanvas* c, const ANPRectF* r) {
  if (!c || !r) return;
  auto& s = c->stack.back();
  ANPRectF d{r->left + s.tx, r->top + s.ty, r->right + s.tx, r->bottom + s.ty};
  s.clip.left = std::max(s.clip.left, d.left);
  s.clip.top = std::max(s.clip.top, d.top);
  s.clip.right = std::min(s.clip.right, d.right);
  s.clip.bottom = std::min(s.clip.bottom, d.bottom);
}
void c_clipPath(ANPCanvas*, const ANPPath*) { LogOnce<5>("canvas clipPath"); }
void c_getTotalMatrix(ANPCanvas*, ANPMatrix*) { LogOnce<6>("canvas getTotalMatrix"); }
bool c_getLocalClipBounds(ANPCanvas* c, ANPRectF* b, bool) {
  if (!c || !b) return false;
  auto& s = c->stack.back();
  *b = ANPRectF{s.clip.left - s.tx, s.clip.top - s.ty, s.clip.right - s.tx, s.clip.bottom - s.ty};
  return s.clip.right > s.clip.left && s.clip.bottom > s.clip.top;
}
bool c_getDeviceClipBounds(ANPCanvas* c, ANPRectI* b) {
  if (!c || !b) return false;
  auto& s = c->stack.back();
  *b = ANPRectI{static_cast<int32_t>(floorf(s.clip.left)), static_cast<int32_t>(floorf(s.clip.top)),
                static_cast<int32_t>(ceilf(s.clip.right)), static_cast<int32_t>(ceilf(s.clip.bottom))};
  return b->right > b->left && b->bottom > b->top;
}

// Source-over fill of a device-space rect, clipped.
void FillRect(ANPCanvas* c, ANPRectF r, ANPColor color) {
  const ANPBitmap& bm = c->bitmap;
  if (!bm.baseAddr) return;
  auto& s = c->stack.back();
  int x0 = std::max<int>(0, static_cast<int>(floorf(std::max(r.left, s.clip.left))));
  int y0 = std::max<int>(0, static_cast<int>(floorf(std::max(r.top, s.clip.top))));
  int x1 = std::min<int>(bm.width, static_cast<int>(ceilf(std::min(r.right, s.clip.right))));
  int y1 = std::min<int>(bm.height, static_cast<int>(ceilf(std::min(r.bottom, s.clip.bottom))));
  uint32_t a = color >> 24, rr = (color >> 16) & 0xFF, g = (color >> 8) & 0xFF, b = color & 0xFF;
  if (a == 0) return;
  for (int y = y0; y < y1; ++y) {
    uint8_t* row = static_cast<uint8_t*>(bm.baseAddr) + y * bm.rowBytes;
    for (int x = x0; x < x1; ++x) {
      if (bm.format == kRGB_565_ANPBitmapFormat) {
        uint16_t* px = reinterpret_cast<uint16_t*>(row) + x;
        uint32_t dr = (*px >> 11) << 3, dg = ((*px >> 5) & 0x3F) << 2, db = (*px & 0x1F) << 3;
        dr = (rr * a + dr * (255 - a)) / 255;
        dg = (g * a + dg * (255 - a)) / 255;
        db = (b * a + db * (255 - a)) / 255;
        *px = static_cast<uint16_t>(((dr >> 3) << 11) | ((dg >> 2) << 5) | (db >> 3));
      } else {  // RGBA_8888, premultiplied, bytes R G B A
        uint8_t* px = row + x * 4;
        uint32_t inv = 255 - a;
        px[0] = static_cast<uint8_t>((rr * a) / 255 + px[0] * inv / 255);
        px[1] = static_cast<uint8_t>((g * a) / 255 + px[1] * inv / 255);
        px[2] = static_cast<uint8_t>((b * a) / 255 + px[2] * inv / 255);
        px[3] = static_cast<uint8_t>(a + px[3] * inv / 255);
      }
    }
  }
}

void c_drawColor(ANPCanvas* c, ANPColor color) {
  if (!c) return;
  FillRect(c, c->stack.back().clip, color);
}
void c_drawPaint(ANPCanvas* c, const ANPPaint* p) {
  if (c && p) FillRect(c, c->stack.back().clip, p->color);
}
void c_drawRect(ANPCanvas* c, const ANPRectF* r, const ANPPaint* p) {
  if (!c || !r || !p) return;
  if (p->style != kFill_ANPPaintStyle) {
    LogOnce<7>("stroked rect");
    return;
  }
  auto& s = c->stack.back();
  uint32_t col = p->color;
  if ((col >> 24) > 0xC0 && ((col >> 16) & 0xFF) < 0x40 && ((col >> 8) & 0xFF) < 0x40 && (col & 0xFF) < 0x40)
    c->darkRect = true;
  FillRect(c, ANPRectF{r->left + s.tx, r->top + s.ty, r->right + s.tx, r->bottom + s.ty}, p->color);
}
// Runs `draw(bitmap, dx, dy)` on a Java Bitmap holding the canvas's clip region (device pixels
// copied in and back out), where (dx, dy) maps canvas-local coordinates into that Bitmap.
template <typename Draw>
void WithJavaBitmap(ANPCanvas* c, Draw draw) {
  const ANPBitmap& bm = c->bitmap;
  JNIEnv* env = GetEnv();
  if (!bm.baseAddr || !g_tj.Init(env)) return;
  auto& s = c->stack.back();
  int x0 = std::max(0, static_cast<int>(floorf(s.clip.left)));
  int y0 = std::max(0, static_cast<int>(floorf(s.clip.top)));
  int x1 = std::min<int>(bm.width, static_cast<int>(ceilf(s.clip.right)));
  int y1 = std::min<int>(bm.height, static_cast<int>(ceilf(s.clip.bottom)));
  if (x1 <= x0 || y1 <= y0) return;
  bool rgb565 = bm.format == kRGB_565_ANPBitmapFormat;
  int bpp = rgb565 ? 2 : 4;
  int w = x1 - x0, h = y1 - y0;
  jobject jbm = env->CallStaticObjectMethod(g_tj.cls, g_tj.bitmap, w, h, static_cast<jboolean>(rgb565));
  if (CheckAndClearException(env, "AnpText.bitmap") || !jbm) return;
  auto copy = [&](bool in) {
    AndroidBitmapInfo info;
    void* px = nullptr;
    if (AndroidBitmap_getInfo(env, jbm, &info) != 0 || AndroidBitmap_lockPixels(env, jbm, &px) != 0)
      return false;
    for (int y = 0; y < h; ++y) {
      uint8_t* dev = static_cast<uint8_t*>(bm.baseAddr) + (y0 + y) * bm.rowBytes + x0 * bpp;
      uint8_t* jv = static_cast<uint8_t*>(px) + y * info.stride;
      if (in) memcpy(jv, dev, static_cast<size_t>(w) * bpp);
      else memcpy(dev, jv, static_cast<size_t>(w) * bpp);
    }
    AndroidBitmap_unlockPixels(env, jbm);
    return true;
  };
  if (copy(true)) {
    draw(env, jbm, s.tx - static_cast<float>(x0), s.ty - static_cast<float>(y0));
    if (!CheckAndClearException(env, "AnpText draw")) copy(false);
  }
  env->DeleteLocalRef(jbm);
}

void c_drawLine(ANPCanvas* c, float x0, float y0, float x1, float y1, const ANPPaint* p) {
  if (!c || !p) return;
  // A short vertical line right after a tap is a TextField caret: bring up the soft keyboard.
  if (fabsf(x1 - x0) < 1.0f && fabsf(y1 - y0) > 2.0f && fabsf(y1 - y0) < 200.0f) {
    NoteTextFieldFocused();
  }
  WithJavaBitmap(c, [&](JNIEnv* env, jobject jbm, float dx, float dy) {
    env->CallStaticVoidMethod(g_tj.cls, g_tj.drawLine, jbm, x0 + dx, y0 + dy, x1 + dx, y1 + dy,
                              static_cast<jint>(p->flags), static_cast<jint>(p->color),
                              p->strokeWidth, static_cast<jint>(p->cap));
  });
}
void c_drawOval(ANPCanvas*, const ANPRectF*, const ANPPaint*) { LogOnce<9>("drawOval"); }
void c_drawPath(ANPCanvas*, const ANPPath*, const ANPPaint*) { LogOnce<10>("drawPath"); }
void c_drawText(ANPCanvas* c, const void* text, uint32_t byteLength, float x, float y,
                const ANPPaint* p) {
  if (!c || !p || !text || !byteLength) return;
  // Light text over a dark highlight = selected text in a focused editable TextField.
  uint32_t col = p->color;
  if (c->darkRect && ((col >> 16) & 0xFF) > 0xD0 && ((col >> 8) & 0xFF) > 0xD0 && (col & 0xFF) > 0xD0)
    NoteTextFieldFocused();
  std::u16string t = ToU16(p, text, byteLength);
  WithJavaBitmap(c, [&](JNIEnv* env, jobject jbm, float dx, float dy) {
    JArgs a(env, p, t);
    env->CallStaticVoidMethod(g_tj.cls, g_tj.drawText, jbm, a.text, x + dx, y + dy, a.path,
                              TfStyle(p), p->textSize, p->scaleX, p->skewX,
                              static_cast<jint>(p->flags), static_cast<jint>(p->color),
                              static_cast<jint>(p->style), p->strokeWidth,
                              static_cast<jint>(p->align));
  });
}
void c_drawPosText(ANPCanvas* c, const void* text, uint32_t byteLength, const float pos[],
                   const ANPPaint* p) {
  if (!c || !p || !text || !byteLength || !pos) return;
  std::u16string t = ToU16(p, text, byteLength);
  WithJavaBitmap(c, [&](JNIEnv* env, jobject jbm, float dx, float dy) {
    // ANP gives one (x, y) per character; AnpText wants one per UTF-16 unit.
    std::vector<float> xy(t.size() * 2);
    size_t ch = 0;
    for (size_t i = 0; i < t.size(); ++i) {
      xy[2 * i] = pos[2 * ch] + dx;
      xy[2 * i + 1] = pos[2 * ch + 1] + dy;
      bool lead = t[i] >= 0xD800 && t[i] < 0xDC00;
      if (!lead) ++ch;
    }
    jfloatArray jpos = env->NewFloatArray(static_cast<jsize>(xy.size()));
    env->SetFloatArrayRegion(jpos, 0, static_cast<jsize>(xy.size()), xy.data());
    JArgs a(env, p, t);
    env->CallStaticVoidMethod(g_tj.cls, g_tj.drawPosText, jbm, a.text, jpos, a.path, TfStyle(p),
                              p->textSize, p->scaleX, p->skewX, static_cast<jint>(p->flags),
                              static_cast<jint>(p->color), static_cast<jint>(p->style),
                              p->strokeWidth);
    env->DeleteLocalRef(jpos);
  });
}
void c_drawBitmap(ANPCanvas*, const ANPBitmap*, float, float, const ANPPaint*) {
  LogOnce<13>("drawBitmap");
}
void c_drawBitmapRect(ANPCanvas*, const ANPBitmap*, const ANPRectI*, const ANPRectF*,
                      const ANPPaint*) {
  LogOnce<14>("drawBitmapRect");
}

}  // namespace

NPError InitTypefaceInterface(void* result) {
  auto* i = static_cast<ANPTypefaceInterfaceV0*>(result);
  i->createFromName = tf_createFromName;
  i->createFromTypeface = tf_createFromTypeface;
  i->getRefCount = tf_getRefCount;
  i->ref = tf_ref;
  i->unref = tf_unref;
  i->getStyle = tf_getStyle;
  i->getFontPath = tf_getFontPath;
  i->getFontDirectoryPath = tf_getFontDirectoryPath;
  return NPERR_NO_ERROR;
}

NPError InitPaintInterface(void* result) {
  auto* i = static_cast<ANPPaintInterfaceV0*>(result);
  i->newPaint = p_new;
  i->deletePaint = p_delete;
  i->getFlags = p_getFlags;
  i->setFlags = p_setFlags;
  i->getColor = p_getColor;
  i->setColor = p_setColor;
  i->getStyle = p_getStyle;
  i->setStyle = p_setStyle;
  i->getStrokeWidth = p_getStrokeWidth;
  i->getStrokeMiter = p_getStrokeMiter;
  i->getStrokeCap = p_getStrokeCap;
  i->getStrokeJoin = p_getStrokeJoin;
  i->setStrokeWidth = p_setStrokeWidth;
  i->setStrokeMiter = p_setStrokeMiter;
  i->setStrokeCap = p_setStrokeCap;
  i->setStrokeJoin = p_setStrokeJoin;
  i->getTextEncoding = p_getTextEncoding;
  i->getTextAlign = p_getTextAlign;
  i->getTextSize = p_getTextSize;
  i->getTextScaleX = p_getTextScaleX;
  i->getTextSkewX = p_getTextSkewX;
  i->setTextEncoding = p_setTextEncoding;
  i->setTextAlign = p_setTextAlign;
  i->setTextSize = p_setTextSize;
  i->setTextScaleX = p_setTextScaleX;
  i->setTextSkewX = p_setTextSkewX;
  i->getTypeface = p_getTypeface;
  i->setTypeface = p_setTypeface;
  i->measureText = p_measureText;
  i->getTextWidths = p_getTextWidths;
  i->getFontMetrics = p_getFontMetrics;
  return NPERR_NO_ERROR;
}

NPError InitCanvasInterface(void* result) {
  auto* i = static_cast<ANPCanvasInterfaceV0*>(result);
  i->newCanvas = c_new;
  i->deleteCanvas = c_delete;
  i->save = c_save;
  i->restore = c_restore;
  i->translate = c_translate;
  i->scale = c_scale;
  i->rotate = c_rotate;
  i->skew = c_skew;
  i->concat = c_concat;
  i->clipRect = c_clipRect;
  i->clipPath = c_clipPath;
  i->getTotalMatrix = c_getTotalMatrix;
  i->getLocalClipBounds = c_getLocalClipBounds;
  i->getDeviceClipBounds = c_getDeviceClipBounds;
  i->drawColor = c_drawColor;
  i->drawPaint = c_drawPaint;
  i->drawLine = c_drawLine;
  i->drawRect = c_drawRect;
  i->drawOval = c_drawOval;
  i->drawPath = c_drawPath;
  i->drawText = c_drawText;
  i->drawPosText = c_drawPosText;
  i->drawBitmap = c_drawBitmap;
  i->drawBitmapRect = c_drawBitmapRect;
  return NPERR_NO_ERROR;
}

}  // namespace fh
