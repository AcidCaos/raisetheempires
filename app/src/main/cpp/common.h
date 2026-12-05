// FlashHost - native NPAPI/ANP host for Adobe Flash Player for Android (armeabi-v7a).
#pragma once

#include <android/log.h>
#include <jni.h>
#include <functional>
#include <string>

#define FH_TAG "FlashHost"
#ifdef NDEBUG
#define LOGD(...) ((void)0)  // release builds: no per-call debug logging
#else
#define LOGD(...) __android_log_print(ANDROID_LOG_DEBUG, FH_TAG, __VA_ARGS__)
#endif
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, FH_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, FH_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, FH_TAG, __VA_ARGS__)

namespace fh {

using Task = std::function<void()>;

// ---- plugin thread (plugin_thread.cpp) -------------------------------------------------
// All NPP_* calls into Flash happen on one thread: a Java HandlerThread whose Looper we
// hook with an eventfd. (Gecko did the same on its Gecko thread.)
void PluginThreadAttach(JNIEnv* env);   // call once, ON the plugin thread
bool IsPluginThread();
void PostToPluginThread(Task task);
void PostToPluginThreadDelayed(int delayMs, Task task);
// Runs task on the plugin thread and waits. Runs inline if already there.
// Returns false on timeout (the task may still run later).
bool RunOnPluginThreadSync(Task task, int timeoutMs);

// ---- JNI helpers (jni_bridge.cpp) -------------------------------------------------------
JavaVM* GetVM();
JNIEnv* GetEnv();                       // env for the current (attached) thread
std::string JStringToUtf8(JNIEnv* env, jstring s);
jstring Utf8ToJString(JNIEnv* env, const char* utf8, size_t len);
inline jstring Utf8ToJString(JNIEnv* env, const std::string& s) {
  return Utf8ToJString(env, s.data(), s.size());
}
bool CheckAndClearException(JNIEnv* env, const char* where);

}  // namespace fh
