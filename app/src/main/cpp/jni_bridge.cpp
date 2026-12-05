// JNI glue between app.flashbrowser.FlashNative (Java) and the native host.
#include "host.h"

#include <android/native_window_jni.h>

#include <pthread.h>

#include <map>
#include <memory>
#include <mutex>
#include <string.h>

namespace fh {
namespace {

JavaVM* g_vm = nullptr;
jclass g_nativeCls = nullptr;   // app/flashbrowser/FlashNative
jclass g_anpTextCls = nullptr;  // app/flashbrowser/AnpText (device text for ANP canvases)
jclass g_jsValueCls = nullptr;  // app/flashbrowser/JsValue
jclass g_stringCls = nullptr;
jmethodID g_strGetBytes, g_strCtor;
jfieldID g_jvType, g_jvB, g_jvI, g_jvD, g_jvS, g_jvObj;
jmethodID g_jvCtor;

struct {
  jmethodID loadPluginClass, getContext, startRequest, cancelRequest, navigate, jsEval, jsRelease,
      showKeyboard, setKeepScreenOn, setContentInverted, enterFullScreen, exitFullScreen,
      setFullScreenOrientation, getCookie, setCookie, pluginStatus, createVideoSurface,
      setVideoRect, releaseVideoSurface;
} g_m;

jstring g_utf8;  // global "UTF-8"

std::vector<std::string> StringArray(JNIEnv* env, jobjectArray arr) {
  std::vector<std::string> out;
  if (!arr) return out;
  jsize n = env->GetArrayLength(arr);
  for (jsize i = 0; i < n; ++i) {
    auto s = static_cast<jstring>(env->GetObjectArrayElement(arr, i));
    out.push_back(JStringToUtf8(env, s));
    env->DeleteLocalRef(s);
  }
  return out;
}

java::JsResult ReadJsValue(JNIEnv* env, jobject v) {
  java::JsResult r;
  if (!v) return r;
  r.type = env->GetIntField(v, g_jvType);
  r.b = env->GetBooleanField(v, g_jvB);
  r.i = env->GetIntField(v, g_jvI);
  r.d = env->GetDoubleField(v, g_jvD);
  r.objId = env->GetIntField(v, g_jvObj);
  auto s = static_cast<jstring>(env->GetObjectField(v, g_jvS));
  if (s) {
    r.s = JStringToUtf8(env, s);
    env->DeleteLocalRef(s);
  }
  return r;
}

jobject MakeJsValue(JNIEnv* env, const java::JsResult& r) {
  jobject v = env->NewObject(g_jsValueCls, g_jvCtor);
  env->SetIntField(v, g_jvType, r.type);
  env->SetBooleanField(v, g_jvB, r.b);
  env->SetIntField(v, g_jvI, r.i);
  env->SetDoubleField(v, g_jvD, r.d);
  env->SetIntField(v, g_jvObj, r.objId);
  if (r.type == kJsString || r.type == kJsError) {
    jstring s = Utf8ToJString(env, r.s);
    env->SetObjectField(v, g_jvS, s);
    env->DeleteLocalRef(s);
  }
  return v;
}

void ToVariant(const java::JsResult& r, NPVariant* v) {
  switch (r.type) {
    case kJsNull: NULL_TO_NPVARIANT(*v); break;
    case kJsBool: BOOLEAN_TO_NPVARIANT(r.b, *v); break;
    case kJsInt: INT32_TO_NPVARIANT(r.i, *v); break;
    case kJsDouble: DOUBLE_TO_NPVARIANT(r.d, *v); break;
    case kJsString: {
      auto* s = static_cast<NPUTF8*>(malloc(r.s.size() + 1));
      memcpy(s, r.s.data(), r.s.size());
      s[r.s.size()] = 0;
      STRINGN_TO_NPVARIANT(s, static_cast<uint32_t>(r.s.size()), *v);
      break;
    }
    default: VOID_TO_NPVARIANT(*v); break;
  }
}

java::JsResult FromVariant(const NPVariant& v) {
  java::JsResult r;
  switch (v.type) {
    case NPVariantType_Null: r.type = kJsNull; break;
    case NPVariantType_Bool: r.type = kJsBool; r.b = v.value.boolValue; break;
    case NPVariantType_Int32: r.type = kJsInt; r.i = v.value.intValue; break;
    case NPVariantType_Double: r.type = kJsDouble; r.d = v.value.doubleValue; break;
    case NPVariantType_String:
      r.type = kJsString;
      r.s.assign(v.value.stringValue.UTF8Characters, v.value.stringValue.UTF8Length);
      break;
    case NPVariantType_Object:
      LOGW("Flash returned an object to JavaScript; passing null");
      r.type = kJsNull;
      break;
    default: r.type = kJsUndefined; break;
  }
  return r;
}

NPObject* ScriptableObject(Instance* inst) {
  if (inst->scriptable) return inst->scriptable;
  NPObject* obj = nullptr;
  const NPPluginFuncs& pf = PluginFuncs();
  if (pf.getvalue && pf.getvalue(&inst->npp, NPPVpluginScriptableNPObject, &obj) == NPERR_NO_ERROR)
    inst->scriptable = obj;  // NPP_GetValue returns it retained; we keep that reference
  return inst->scriptable;
}

// ----------------------------------------------------------------- natives -----------------
void JNICALL nAttachPluginThread(JNIEnv* env, jclass) { PluginThreadAttach(env); }

jstring JNICALL nLoadPlugin(JNIEnv* env, jclass, jstring lib, jstring dataDir, jstring ua) {
  std::string err;
  if (HostLoadPlugin(env, JStringToUtf8(env, lib), JStringToUtf8(env, dataDir),
                     JStringToUtf8(env, ua), &err))
    return nullptr;
  LOGE("plugin load failed: %s", err.c_str());
  return Utf8ToJString(env, err);
}

void JNICALL nCreateInstance(JNIEnv* env, jclass, jint id, jobjectArray names, jobjectArray values,
                             jstring src, jstring page, jint elementJsId, jobject surface, jint w,
                             jint h) {
  auto n = StringArray(env, names);
  auto v = StringArray(env, values);
  std::string s = JStringToUtf8(env, src), p = JStringToUtf8(env, page);
  ANativeWindow* win = surface ? ANativeWindow_fromSurface(env, surface) : nullptr;
  PostToPluginThread([=]() mutable {
    HostCreateInstance(id, std::move(n), std::move(v), s, p, elementJsId, win, w, h);
  });
}

void JNICALL nSurfaceChanged(JNIEnv* env, jclass, jint id, jobject surface, jint w, jint h) {
  ANativeWindow* win = surface ? ANativeWindow_fromSurface(env, surface) : nullptr;
  PostToPluginThread([=]() { HostSetWindow(id, win, w, h); });
}

void JNICALL nDestroyInstance(JNIEnv*, jclass, jint id) {
  PostToPluginThread([id]() { HostDestroyInstance(id); });
}

void JNICALL nTouch(JNIEnv*, jclass, jint id, jint action, jint x, jint y, jint mode) {
  PostToPluginThread([=]() { HostTouch(id, action, x, y, mode); });
}

void JNICALL nKey(JNIEnv*, jclass, jint id, jint action, jint keyCode, jint unichar, jint mods,
                  jint repeat) {
  PostToPluginThread([=]() { HostKey(id, action, keyCode, unichar, mods, repeat); });
}

void JNICALL nLifecycle(JNIEnv*, jclass, jint id, jint action) {
  PostToPluginThread([=]() { HostSendLifecycle(id, static_cast<ANPLifecycleAction>(action)); });
}

void JNICALL nExitFullScreen(JNIEnv*, jclass, jint id) {
  PostToPluginThread([id]() { HostExitFullScreen(id); });
}

void JNICALL nStreamStart(JNIEnv* env, jclass, jlong token, jstring url, jstring mime, jlong len,
                          jlong lastModified, jstring headers) {
  HostStreamStart(token, JStringToUtf8(env, url), JStringToUtf8(env, mime), len, lastModified,
                  JStringToUtf8(env, headers));
}

jlong JNICALL nStreamData(JNIEnv* env, jclass, jlong token, jbyteArray data, jint len) {
  std::vector<uint8_t> buf(static_cast<size_t>(len));
  env->GetByteArrayRegion(data, 0, len, reinterpret_cast<jbyte*>(buf.data()));
  HostStreamData(token, std::move(buf));
  return HostStreamPendingBytes();
}

jlong JNICALL nPendingBytes(JNIEnv*, jclass) { return HostStreamPendingBytes(); }

void JNICALL nStreamEnd(JNIEnv*, jclass, jlong token, jint reason) {
  HostStreamEnd(token, static_cast<NPReason>(reason));
}

jboolean JNICALL nHasMethod(JNIEnv* env, jclass, jint id, jstring jname) {
  std::string name = JStringToUtf8(env, jname);
  auto result = std::make_shared<std::atomic<bool>>(false);
  RunOnPluginThreadSync(
      [id, name, result]() {
        Instance* inst = FindInstance(id);
        if (!inst || !inst->running) return;
        NPObject* o = ScriptableObject(inst);
        if (!o || !o->_class || !o->_class->hasMethod) return;
        NPIdentifier ident = HostStringIdentifier(name.c_str());
        *result = o->_class->hasMethod(o, ident);
      },
      3000);
  return *result ? JNI_TRUE : JNI_FALSE;
}

jobject JNICALL nInvoke(JNIEnv* env, jclass, jint id, jstring jname, jobjectArray jargs) {
  std::string name = JStringToUtf8(env, jname);
  std::vector<java::JsResult> args;
  if (jargs) {
    jsize n = env->GetArrayLength(jargs);
    for (jsize i = 0; i < n; ++i) {
      jobject a = env->GetObjectArrayElement(jargs, i);
      args.push_back(ReadJsValue(env, a));
      env->DeleteLocalRef(a);
    }
  }
  struct Out {
    java::JsResult r;
  };
  auto out = std::make_shared<Out>();
  out->r.type = kJsError;
  out->r.s = "plugin not ready";
  bool done = RunOnPluginThreadSync(
      [id, name, args, out]() {
        Instance* inst = FindInstance(id);
        if (!inst || !inst->running) return;
        NPObject* o = ScriptableObject(inst);
        if (!o || !o->_class || !o->_class->invoke) return;
        std::vector<NPVariant> v(args.size());
        for (size_t i = 0; i < args.size(); ++i) ToVariant(args[i], &v[i]);
        NPVariant res;
        VOID_TO_NPVARIANT(res);
        bool ok = o->_class->invoke(o, HostStringIdentifier(name.c_str()), v.data(),
                                    static_cast<uint32_t>(v.size()), &res);
        for (auto& x : v) HostReleaseVariant(&x);
        if (ok) {
          out->r = FromVariant(res);
        } else {
          out->r.type = kJsError;
          out->r.s = "Error calling method on NPObject";
        }
        HostReleaseVariant(&res);
      },
      10000);
  if (!done) {
    out->r = java::JsResult();
    out->r.type = kJsError;
    out->r.s = "timeout waiting for Flash";
  }
  return MakeJsValue(env, out->r);
}

const JNINativeMethod kNatives[] = {
    {"nativeAttachPluginThread", "()V", reinterpret_cast<void*>(nAttachPluginThread)},
    {"nativeLoadPlugin", "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;",
     reinterpret_cast<void*>(nLoadPlugin)},
    {"nativeCreateInstance",
     "(I[Ljava/lang/String;[Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;ILandroid/view/"
     "Surface;II)V",
     reinterpret_cast<void*>(nCreateInstance)},
    {"nativeSurfaceChanged", "(ILandroid/view/Surface;II)V", reinterpret_cast<void*>(nSurfaceChanged)},
    {"nativeDestroyInstance", "(I)V", reinterpret_cast<void*>(nDestroyInstance)},
    {"nativeTouch", "(IIIII)V", reinterpret_cast<void*>(nTouch)},
    {"nativeKey", "(IIIIII)V", reinterpret_cast<void*>(nKey)},
    {"nativeLifecycle", "(II)V", reinterpret_cast<void*>(nLifecycle)},
    {"nativeExitFullScreen", "(I)V", reinterpret_cast<void*>(nExitFullScreen)},
    {"nativeStreamStart", "(JLjava/lang/String;Ljava/lang/String;JJLjava/lang/String;)V",
     reinterpret_cast<void*>(nStreamStart)},
    {"nativeStreamData", "(J[BI)J", reinterpret_cast<void*>(nStreamData)},
    {"nativeStreamEnd", "(JI)V", reinterpret_cast<void*>(nStreamEnd)},
    {"nativePendingBytes", "()J", reinterpret_cast<void*>(nPendingBytes)},
    {"nativeHasMethod", "(ILjava/lang/String;)Z", reinterpret_cast<void*>(nHasMethod)},
    {"nativeInvoke", "(ILjava/lang/String;[Lapp/flashbrowser/JsValue;)Lapp/flashbrowser/JsValue;",
     reinterpret_cast<void*>(nInvoke)},
};

jclass GlobalClass(JNIEnv* env, const char* name) {
  jclass c = env->FindClass(name);
  if (!c) return nullptr;
  auto g = static_cast<jclass>(env->NewGlobalRef(c));
  env->DeleteLocalRef(c);
  return g;
}

}  // namespace

// --------------------------------------------------------------- helpers (common.h) --------
JavaVM* GetVM() { return g_vm; }

namespace {
pthread_key_t g_detachKey;
pthread_once_t g_detachOnce = PTHREAD_ONCE_INIT;
void DetachOnExit(void*) { g_vm->DetachCurrentThread(); }
void MakeDetachKey() { pthread_key_create(&g_detachKey, DetachOnExit); }
}  // namespace

JNIEnv* GetEnv() {
  JNIEnv* env = nullptr;
  if (g_vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) == JNI_OK) return env;
  // A Flash-internal thread calling back into us: attach it, and detach automatically when
  // the thread exits (ART aborts the process if an attached thread exits without detaching).
  if (g_vm->AttachCurrentThread(&env, nullptr) != JNI_OK) return nullptr;
  pthread_once(&g_detachOnce, MakeDetachKey);
  pthread_setspecific(g_detachKey, env);
  return env;
}

std::string JStringToUtf8(JNIEnv* env, jstring s) {
  if (!s) return std::string();
  auto bytes = static_cast<jbyteArray>(env->CallObjectMethod(s, g_strGetBytes, g_utf8));
  if (!bytes) return std::string();
  jsize n = env->GetArrayLength(bytes);
  std::string out(static_cast<size_t>(n), '\0');
  env->GetByteArrayRegion(bytes, 0, n, reinterpret_cast<jbyte*>(&out[0]));
  env->DeleteLocalRef(bytes);
  return out;
}

jstring Utf8ToJString(JNIEnv* env, const char* utf8, size_t len) {
  jbyteArray b = env->NewByteArray(static_cast<jsize>(len));
  env->SetByteArrayRegion(b, 0, static_cast<jsize>(len), reinterpret_cast<const jbyte*>(utf8));
  auto s = static_cast<jstring>(env->NewObject(g_stringCls, g_strCtor, b, g_utf8));
  env->DeleteLocalRef(b);
  return s;
}

bool CheckAndClearException(JNIEnv* env, const char* where) {
  if (!env->ExceptionCheck()) return false;
  LOGE("Java exception in %s", where);
  env->ExceptionDescribe();
  env->ExceptionClear();
  return true;
}

// ------------------------------------------------------------ calls into Java --------------
namespace java {

jclass LoadPluginClass(JNIEnv* env, const char* className) {
  jstring n = Utf8ToJString(env, className, strlen(className));
  auto c = static_cast<jclass>(env->CallStaticObjectMethod(g_nativeCls, g_m.loadPluginClass, n));
  env->DeleteLocalRef(n);
  if (CheckAndClearException(env, "loadPluginClass")) return nullptr;
  return c;
}

jobject GetContext(JNIEnv* env) {
  jobject c = env->CallStaticObjectMethod(g_nativeCls, g_m.getContext);
  if (CheckAndClearException(env, "getContext")) return nullptr;
  return c;
}

void StartRequest(int instanceId, int64_t token, const std::string& url, const std::string& method,
                  const std::string& headers, const std::vector<uint8_t>* body) {
  JNIEnv* env = GetEnv();
  jstring u = Utf8ToJString(env, url), m = Utf8ToJString(env, method),
          h = Utf8ToJString(env, headers);
  jbyteArray b = nullptr;
  if (body) {
    b = env->NewByteArray(static_cast<jsize>(body->size()));
    env->SetByteArrayRegion(b, 0, static_cast<jsize>(body->size()),
                            reinterpret_cast<const jbyte*>(body->data()));
  }
  env->CallStaticVoidMethod(g_nativeCls, g_m.startRequest, instanceId, static_cast<jlong>(token), u,
                            m, h, b);
  CheckAndClearException(env, "startRequest");
  env->DeleteLocalRef(u);
  env->DeleteLocalRef(m);
  env->DeleteLocalRef(h);
  if (b) env->DeleteLocalRef(b);
}

void CancelRequest(int64_t token) {
  JNIEnv* env = GetEnv();
  env->CallStaticVoidMethod(g_nativeCls, g_m.cancelRequest, static_cast<jlong>(token));
  CheckAndClearException(env, "cancelRequest");
}

void Navigate(int instanceId, const std::string& url, const std::string& target) {
  JNIEnv* env = GetEnv();
  jstring u = Utf8ToJString(env, url), t = Utf8ToJString(env, target);
  env->CallStaticVoidMethod(g_nativeCls, g_m.navigate, instanceId, u, t);
  CheckAndClearException(env, "navigate");
  env->DeleteLocalRef(u);
  env->DeleteLocalRef(t);
}

bool JsEval(int instanceId, const std::string& expr, JsResult* out) {
  JNIEnv* env = GetEnv();
  jstring e = Utf8ToJString(env, expr);
  jobject v = env->CallStaticObjectMethod(g_nativeCls, g_m.jsEval, instanceId, e);
  env->DeleteLocalRef(e);
  if (CheckAndClearException(env, "jsEval") || !v) return false;
  *out = ReadJsValue(env, v);
  env->DeleteLocalRef(v);
  return out->type != kJsError;
}

void JsRelease(int instanceId, int objId) {
  JNIEnv* env = GetEnv();
  env->CallStaticVoidMethod(g_nativeCls, g_m.jsRelease, instanceId, objId);
  CheckAndClearException(env, "jsRelease");
}

#define FH_SIMPLE_CALL(fn, mid, ...)                                   \
  do {                                                                \
    JNIEnv* env = GetEnv();                                           \
    env->CallStaticVoidMethod(g_nativeCls, g_m.mid, __VA_ARGS__);     \
    CheckAndClearException(env, #fn);                                 \
  } while (0)

void ShowKeyboard(int id, bool show) { FH_SIMPLE_CALL(ShowKeyboard, showKeyboard, id, (jboolean)show); }
void SetKeepScreenOn(bool on) { FH_SIMPLE_CALL(SetKeepScreenOn, setKeepScreenOn, (jboolean)on); }
void SetContentInverted(int id, bool inv) {
  FH_SIMPLE_CALL(SetContentInverted, setContentInverted, id, (jboolean)inv);
}
void EnterFullScreen(int id, jobject view) { FH_SIMPLE_CALL(EnterFullScreen, enterFullScreen, id, view); }
void ExitFullScreen(int id) { FH_SIMPLE_CALL(ExitFullScreen, exitFullScreen, id); }
void SetFullScreenOrientation(int id, int o) {
  FH_SIMPLE_CALL(SetFullScreenOrientation, setFullScreenOrientation, id, o);
}

std::string GetCookie(const std::string& url) {
  JNIEnv* env = GetEnv();
  jstring u = Utf8ToJString(env, url);
  auto r = static_cast<jstring>(env->CallStaticObjectMethod(g_nativeCls, g_m.getCookie, u));
  env->DeleteLocalRef(u);
  if (CheckAndClearException(env, "getCookie")) return std::string();
  std::string s = JStringToUtf8(env, r);
  if (r) env->DeleteLocalRef(r);
  return s;
}

void SetCookie(const std::string& url, const std::string& value) {
  JNIEnv* env = GetEnv();
  jstring u = Utf8ToJString(env, url), v = Utf8ToJString(env, value);
  env->CallStaticVoidMethod(g_nativeCls, g_m.setCookie, u, v);
  CheckAndClearException(env, "setCookie");
  env->DeleteLocalRef(u);
  env->DeleteLocalRef(v);
}

void PluginStatus(const std::string& msg) {
  JNIEnv* env = GetEnv();
  jstring m = Utf8ToJString(env, msg);
  env->CallStaticVoidMethod(g_nativeCls, g_m.pluginStatus, m);
  CheckAndClearException(env, "pluginStatus");
  env->DeleteLocalRef(m);
}

// Video windows: native keeps window -> key; Java keys its SurfaceTextures by the same key.
std::mutex g_videoMu;
std::map<void*, jlong> g_videoKeys;
jlong g_nextVideoKey = 1;

ANativeWindow* CreateVideoWindow(int instanceId) {
  JNIEnv* env = GetEnv();
  jlong key;
  {
    std::lock_guard<std::mutex> lock(g_videoMu);
    key = g_nextVideoKey++;
  }
  jobject surface =
      env->CallStaticObjectMethod(g_nativeCls, g_m.createVideoSurface, instanceId, key);
  if (CheckAndClearException(env, "createVideoSurface") || !surface) return nullptr;
  ANativeWindow* w = ANativeWindow_fromSurface(env, surface);
  env->DeleteLocalRef(surface);
  if (w) {
    std::lock_guard<std::mutex> lock(g_videoMu);
    g_videoKeys[w] = key;
  }
  return w;
}

static jlong VideoKey(void* window) {
  std::lock_guard<std::mutex> lock(g_videoMu);
  auto it = g_videoKeys.find(window);
  return it == g_videoKeys.end() ? 0 : it->second;
}

void SetVideoRect(int instanceId, void* window, float l, float t, float r, float b) {
  jlong key = VideoKey(window);
  if (!key) return;
  JNIEnv* env = GetEnv();
  env->CallStaticVoidMethod(g_nativeCls, g_m.setVideoRect, instanceId, key, l, t, r, b);
  CheckAndClearException(env, "setVideoRect");
}

void ReleaseVideoWindow(int instanceId, void* window) {
  jlong key = VideoKey(window);
  if (!key) return;
  {
    std::lock_guard<std::mutex> lock(g_videoMu);
    g_videoKeys.erase(window);
  }
  JNIEnv* env = GetEnv();
  env->CallStaticVoidMethod(g_nativeCls, g_m.releaseVideoSurface, instanceId, key);
  CheckAndClearException(env, "releaseVideoSurface");
  ANativeWindow_release(static_cast<ANativeWindow*>(window));
}

jclass AnpTextClass() { return g_anpTextCls; }

}  // namespace java

}  // namespace fh

extern "C" JNIEXPORT jint JNI_OnLoad(JavaVM* vm, void*) {
  using namespace fh;
  g_vm = vm;
  JNIEnv* env = nullptr;
  if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;

  g_nativeCls = GlobalClass(env, "app/flashbrowser/FlashNative");
  g_jsValueCls = GlobalClass(env, "app/flashbrowser/JsValue");
  g_anpTextCls = GlobalClass(env, "app/flashbrowser/AnpText");
  g_stringCls = GlobalClass(env, "java/lang/String");
  if (!g_nativeCls || !g_jsValueCls || !g_stringCls) return JNI_ERR;

  g_strGetBytes = env->GetMethodID(g_stringCls, "getBytes", "(Ljava/lang/String;)[B");
  g_strCtor = env->GetMethodID(g_stringCls, "<init>", "([BLjava/lang/String;)V");
  jstring utf8 = env->NewStringUTF("UTF-8");
  g_utf8 = static_cast<jstring>(env->NewGlobalRef(utf8));
  env->DeleteLocalRef(utf8);

  g_jvCtor = env->GetMethodID(g_jsValueCls, "<init>", "()V");
  g_jvType = env->GetFieldID(g_jsValueCls, "type", "I");
  g_jvB = env->GetFieldID(g_jsValueCls, "b", "Z");
  g_jvI = env->GetFieldID(g_jsValueCls, "i", "I");
  g_jvD = env->GetFieldID(g_jsValueCls, "d", "D");
  g_jvS = env->GetFieldID(g_jsValueCls, "s", "Ljava/lang/String;");
  g_jvObj = env->GetFieldID(g_jsValueCls, "objId", "I");

  jclass c = g_nativeCls;
  g_m.loadPluginClass = env->GetStaticMethodID(c, "loadPluginClass", "(Ljava/lang/String;)Ljava/lang/Class;");
  g_m.getContext = env->GetStaticMethodID(c, "getContext", "()Landroid/content/Context;");
  g_m.startRequest = env->GetStaticMethodID(
      c, "startRequest", "(IJLjava/lang/String;Ljava/lang/String;Ljava/lang/String;[B)V");
  g_m.cancelRequest = env->GetStaticMethodID(c, "cancelRequest", "(J)V");
  g_m.navigate = env->GetStaticMethodID(c, "navigate", "(ILjava/lang/String;Ljava/lang/String;)V");
  g_m.jsEval = env->GetStaticMethodID(c, "jsEval", "(ILjava/lang/String;)Lapp/flashbrowser/JsValue;");
  g_m.jsRelease = env->GetStaticMethodID(c, "jsRelease", "(II)V");
  g_m.showKeyboard = env->GetStaticMethodID(c, "showKeyboard", "(IZ)V");
  g_m.setKeepScreenOn = env->GetStaticMethodID(c, "setKeepScreenOn", "(Z)V");
  g_m.setContentInverted = env->GetStaticMethodID(c, "setContentInverted", "(IZ)V");
  g_m.enterFullScreen = env->GetStaticMethodID(c, "enterFullScreen", "(ILjava/lang/Object;)V");
  g_m.exitFullScreen = env->GetStaticMethodID(c, "exitFullScreen", "(I)V");
  g_m.setFullScreenOrientation = env->GetStaticMethodID(c, "setFullScreenOrientation", "(II)V");
  g_m.getCookie = env->GetStaticMethodID(c, "getCookie", "(Ljava/lang/String;)Ljava/lang/String;");
  g_m.setCookie = env->GetStaticMethodID(c, "setCookie", "(Ljava/lang/String;Ljava/lang/String;)V");
  g_m.pluginStatus = env->GetStaticMethodID(c, "pluginStatus", "(Ljava/lang/String;)V");
  g_m.createVideoSurface = env->GetStaticMethodID(c, "createVideoSurface", "(IJ)Landroid/view/Surface;");
  g_m.setVideoRect = env->GetStaticMethodID(c, "setVideoRect", "(IJFFFF)V");
  g_m.releaseVideoSurface = env->GetStaticMethodID(c, "releaseVideoSurface", "(IJ)V");
  if (env->ExceptionCheck()) {
    env->ExceptionDescribe();
    env->ExceptionClear();
    return JNI_ERR;
  }

  if (env->RegisterNatives(c, kNatives, sizeof(kNatives) / sizeof(kNatives[0])) != 0) {
    LOGE("RegisterNatives failed");
    return JNI_ERR;
  }
  return JNI_VERSION_1_6;
}
