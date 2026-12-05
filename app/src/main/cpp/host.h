// NPAPI host state shared between host.cpp, npruntime.cpp, anp.cpp and jni_bridge.cpp.
#pragma once

#include "common.h"

#include "android_npapi.h"
#include "npapi.h"
#include "npfunctions.h"
#include "npruntime.h"

#include <android/native_window.h>

#include <atomic>
#include <cstdint>
#include <deque>
#include <map>
#include <memory>
#include <mutex>
#include <set>
#include <string>
#include <vector>

namespace fh {

struct JsObject;

struct Stream {
  int64_t token = 0;
  int instanceId = 0;
  std::string requestedUrl;   // what the plugin asked for (used for NPP_URLNotify)
  std::string url;            // final URL (after redirects)
  std::string mime;
  std::string headers;
  NPStream np{};
  bool notify = false;
  void* notifyData = nullptr;
  bool started = false;       // NPP_NewStream called
  bool finished = false;      // network side done
  bool closed = false;        // NPP_DestroyStream called
  NPReason endReason = NPRES_DONE;
  uint16_t stype = NP_NORMAL;
  std::deque<std::vector<uint8_t>> pending;
  size_t pendingFront = 0;    // bytes of pending.front() already delivered
  int32_t offset = 0;
  bool pumpScheduled = false;
  std::string asFilePath;
  FILE* asFile = nullptr;
};

struct Instance {
  int id = 0;
  NPP_t npp{};
  std::string mime = "application/x-shockwave-flash";
  std::vector<std::string> argn, argv;
  std::string srcUrl;
  std::string pageUrl;
  ANativeWindow* window = nullptr;
  int width = 0, height = 0;
  NPWindow npWindow{};
  int32_t drawingModel = 0;
  uint32_t acceptEvents = 0;
  // Current touch gesture (HostTouch): start point and whether it moved past the tap slop.
  int touchDownX = 0, touchDownY = 0;
  bool touchMoved = false;
  bool running = false;
  bool fullScreen = false;
  bool drawPending = false;
  int32_t fullScreenOrientation = 0;
  jobject fullScreenView = nullptr;  // global ref
  NPObject* scriptable = nullptr;
  JsObject* windowObject = nullptr;
  JsObject* elementObject = nullptr;
  int elementJsId = -1;
  std::map<int64_t, std::unique_ptr<Stream>> streams;
  std::set<uint32_t> timers;
};

// ---- host.cpp -----------------------------------------------------------------------------
bool HostLoadPlugin(JNIEnv* env, const std::string& libPath, const std::string& dataDir,
                    const std::string& userAgent, std::string* error);
bool HostIsLoaded();
const NPPluginFuncs& PluginFuncs();
const std::string& HostDataDir();

Instance* FindInstance(int id);
Instance* FromNPP(NPP npp);

void HostCreateInstance(int id, std::vector<std::string> names, std::vector<std::string> values,
                        std::string srcUrl, std::string pageUrl, int elementJsId,
                        ANativeWindow* window, int w, int h);
void HostSetWindow(int id, ANativeWindow* window, int w, int h);
void HostDestroyInstance(int id);
int16_t HostSendEvent(Instance* inst, ANPEvent* event);
void HostSendLifecycle(int id, ANPLifecycleAction action);
// Touch input modes (Settings > Flash Player > Touch input).
enum { kTouchModeDesktop = 0, kTouchModeMouse = 1, kTouchModeTouch = 2 };
void HostTouch(int id, int action, int x, int y, int mode);
// Text-field focus detection: Flash never asks for the soft keyboard, but it starts drawing a
// caret (ANP drawLine) right after a click lands in an editable TextField.
void NoteFlashTap(int id);
int TakeRecentTap();  // instance id of a tap in the last 1.5 s not yet used, else -1
// Flash drew a focused editable TextField (caret, or selected text over its highlight).
void NoteTextFieldFocused();
// Flash said the text field lost focus (ANP showKeyboard(false)).
void NoteTextFieldBlurred();
void HostKey(int id, int action, int keyCode, int unichar, int modifiers, int repeat);
void HostExitFullScreen(int id);

// stream callbacks from the Java network loader (any thread)
int64_t HostStreamPendingBytes();
void HostStreamStart(int64_t token, std::string url, std::string mime, int64_t length,
                     int64_t lastModified, std::string headers);
void HostStreamData(int64_t token, std::vector<uint8_t> data);
void HostStreamEnd(int64_t token, NPReason reason);

// ---- npruntime.cpp --------------------------------------------------------------------------
void InitRuntimeFuncs(NPNetscapeFuncs* f);
JsObject* NewJsObject(Instance* inst, int jsId);  // returned with refcount 1
bool IsJsObject(NPObject* o);
int JsObjectId(NPObject* o);
// Evaluate `expr` (built by the caller) in the page and convert the result.
bool RunJs(Instance* inst, const std::string& expr, NPVariant* result);
void AppendJsLiteral(std::string& out, const NPVariant& v);
void AppendJsString(std::string& out, const char* s, size_t len);
void ReleaseInstanceObjects(Instance* inst);
NPIdentifier HostStringIdentifier(const char* name);
void HostReleaseVariant(NPVariant* v);

// ---- anp.cpp --------------------------------------------------------------------------------
NPError AnpGetValue(NPP npp, int variable, void* result, bool* handled);

// ---- jni_bridge.cpp: calls into Java (FlashNative static methods) -------------------------
namespace java {
jclass AnpTextClass();  // global ref to app.flashbrowser.AnpText (may be null)
jclass LoadPluginClass(JNIEnv* env, const char* className);  // local ref
jobject GetContext(JNIEnv* env);                             // local ref
void StartRequest(int instanceId, int64_t token, const std::string& url, const std::string& method,
                  const std::string& headers, const std::vector<uint8_t>* body);
void CancelRequest(int64_t token);
void Navigate(int instanceId, const std::string& url, const std::string& target);
// Returns false on timeout/error. On success fills type and the matching field.
struct JsResult {
  int type = 0;  // JsValue.* constants
  bool b = false;
  int32_t i = 0;
  double d = 0;
  std::string s;
  int objId = 0;
};
bool JsEval(int instanceId, const std::string& expr, JsResult* out);
void JsRelease(int instanceId, int objId);
void ShowKeyboard(int instanceId, bool show);
void SetKeepScreenOn(bool on);
void SetContentInverted(int instanceId, bool inverted);
void EnterFullScreen(int instanceId, jobject view);
void ExitFullScreen(int instanceId);
void SetFullScreenOrientation(int instanceId, int orientation);
std::string GetCookie(const std::string& url);
void SetCookie(const std::string& url, const std::string& value);
void PluginStatus(const std::string& msg);
ANativeWindow* CreateVideoWindow(int instanceId);  // acquired reference, or nullptr
void SetVideoRect(int instanceId, void* window, float l, float t, float r, float b);
void ReleaseVideoWindow(int instanceId, void* window);
}  // namespace java

// JsValue type constants (must match JsValue.java)
enum JsType {
  kJsUndefined = 0,
  kJsNull = 1,
  kJsBool = 2,
  kJsInt = 3,
  kJsDouble = 4,
  kJsString = 5,
  kJsObject = 6,
  kJsError = 7,
};

}  // namespace fh
