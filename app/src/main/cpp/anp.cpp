// ANP ("Android NPAPI") interfaces handed to Flash via NPN_GetValue.
// Same set Firefox 55 offered: log, audio v0/v1, event, system v1/v2, window v0/v2,
// native window v0, video v1, plus stubbed typeface/paint/canvas/surface. Bitmap, matrix,
// path and OpenGL-v0 are refused, so Flash uses the OpenGL drawing model, as in Firefox.
#include "host.h"

#include <android/native_window.h>
#include <android/native_window_jni.h>

#include <stdarg.h>
#include <stdio.h>
#include <string.h>
#include <pthread.h>
#include <sys/resource.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <string>
#include <vector>
#include <mutex>
#include <thread>

extern "C" int32_t fh_ANativeWindow_unlockAndPost(ANativeWindow* w);  // symbol_resolver.cpp

namespace fh {
void LogFlashBacktrace(const char* what);  // crash_handler.cpp
void RegisterFlashNatives(JNIEnv* env, jclass cls, const char* className);  // flash_patches.cpp

// anp_graphics.cpp
NPError InitTypefaceInterface(void* result);
NPError InitPaintInterface(void* result);
NPError InitCanvasInterface(void* result);

namespace {

// ------------------------------------------------------------------------- log ------------
void anp_log(ANPLogType type, const char format[], ...) {
  char buf[1024];
  va_list ap;
  va_start(ap, format);
  vsnprintf(buf, sizeof(buf), format, ap);
  va_end(ap);
  int prio = type == kError_ANPLogType     ? ANDROID_LOG_ERROR
             : type == kWarning_ANPLogType ? ANDROID_LOG_WARN
                                           : ANDROID_LOG_DEBUG;
  __android_log_print(prio, "FlashPlugin", "%s", buf);
}

// ------------------------------------------------------------------------- event ----------
void anp_event_postEvent(NPP npp, const ANPEvent* event) {
  Instance* inst = FromNPP(npp);
  if (!inst || !event) return;
  int id = inst->id;
  ANPEvent copy = *event;
#ifndef NDEBUG
  {
    static int logged = 0;
    if (logged < 40 || !IsPluginThread()) {
      logged++;
      const auto* w = reinterpret_cast<const int32_t*>(&event->data);
      LOGD("postEvent type=%d data=%x,%x,%x,%x tid=%d", event->eventType, w[0], w[1], w[2], w[3],
           gettid());
      if (w[1] == 0x10) LogFlashBacktrace("postEvent 0x10");
    }
  }
#endif
  PostToPluginThread([id, copy]() mutable {
    if (Instance* i = FindInstance(id)) HostSendEvent(i, &copy);
  });
}

// ------------------------------------------------------------------------- surface --------
// Full screen: Flash draws in software into its Java view (FlashPaintSurface, a SurfaceView)
// through lock/unlock, like Android WebKit's ANPSurfaceInterface.
struct LockedSurface {
  jobject view;  // global ref
  ANativeWindow* window;
};
std::vector<LockedSurface> g_lockedSurfaces;  // plugin thread only

ANativeWindow* WindowForSurfaceView(JNIEnv* env, jobject view) {
  static jclass surfaceViewClass = nullptr, surfaceClass = nullptr;
  static jmethodID getHolder = nullptr, getSurface = nullptr;
  if (!surfaceViewClass) {
    surfaceViewClass = static_cast<jclass>(env->NewGlobalRef(env->FindClass("android/view/SurfaceView")));
    surfaceClass = static_cast<jclass>(env->NewGlobalRef(env->FindClass("android/view/Surface")));
    jclass holderClass = env->FindClass("android/view/SurfaceHolder");
    getHolder = env->GetMethodID(surfaceViewClass, "getHolder", "()Landroid/view/SurfaceHolder;");
    getSurface = env->GetMethodID(holderClass, "getSurface", "()Landroid/view/Surface;");
    env->DeleteLocalRef(holderClass);
    CheckAndClearException(env, "ANP surface init");
  }
  if (env->IsInstanceOf(view, surfaceClass)) return ANativeWindow_fromSurface(env, view);
  if (!env->IsInstanceOf(view, surfaceViewClass)) return nullptr;
  jobject holder = env->CallObjectMethod(view, getHolder);
  if (CheckAndClearException(env, "SurfaceView.getHolder") || !holder) return nullptr;
  jobject surface = env->CallObjectMethod(holder, getSurface);
  env->DeleteLocalRef(holder);
  if (CheckAndClearException(env, "SurfaceHolder.getSurface") || !surface) return nullptr;
  ANativeWindow* w = ANativeWindow_fromSurface(env, surface);
  env->DeleteLocalRef(surface);
  return w;
}

bool anp_surface_lock(JNIEnv* env, jobject view, ANPBitmap* bitmap, ANPRectI* dirty) {
  if (!env) env = GetEnv();
  if (!bitmap) return false;
  bitmap->baseAddr = nullptr;
  if (!env || !view) return false;
  ANativeWindow* w = WindowForSurfaceView(env, view);
  if (!w) return false;
  ARect r{};
  ARect* rp = nullptr;
  if (dirty) {
    r = ARect{dirty->left, dirty->top, dirty->right, dirty->bottom};
    rp = &r;
  }
  ANativeWindow_Buffer b;
  if (ANativeWindow_lock(w, &b, rp) != 0) {
    ANativeWindow_release(w);
    return false;
  }
  int bpp = b.format == WINDOW_FORMAT_RGB_565 ? 2 : 4;
  bitmap->baseAddr = b.bits;
  bitmap->format = bpp == 2 ? kRGB_565_ANPBitmapFormat : kRGBA_8888_ANPBitmapFormat;
  bitmap->width = b.width;
  bitmap->height = b.height;
  bitmap->rowBytes = b.stride * bpp;
  if (dirty) *dirty = ANPRectI{r.left, r.top, r.right, r.bottom};
  g_lockedSurfaces.push_back({env->NewGlobalRef(view), w});
  static bool logged = false;
  if (!logged) {
    logged = true;
    LOGI("full screen: first ANP surface lock %dx%d fmt %d", b.width, b.height, b.format);
  }
  return true;
}

void anp_surface_unlock(JNIEnv* env, jobject view) {
  if (!env) env = GetEnv();
  for (auto it = g_lockedSurfaces.begin(); it != g_lockedSurfaces.end(); ++it) {
    if (env->IsSameObject(it->view, view)) {
      fh_ANativeWindow_unlockAndPost(it->window);  // counts frames for the fps log
      ANativeWindow_release(it->window);
      env->DeleteGlobalRef(it->view);
      g_lockedSurfaces.erase(it);
      return;
    }
  }
}

// ------------------------------------------------------------------------- system ---------
const char* anp_system_getApplicationDataDirectoryV1() { return HostDataDir().c_str(); }
const char* anp_system_getApplicationDataDirectoryV2(NPP) { return HostDataDir().c_str(); }

jclass anp_system_loadJavaClass(NPP, const char* className) {
  JNIEnv* env = GetEnv();
  jclass c = java::LoadPluginClass(env, className);
  LOGD("loadJavaClass(%s) -> %p", className, c);
  if (c) {
    // Flash's own native registration cannot find classes from our class loader, and some of
    // these classes are created by Flash's Java code without going through loadJavaClass
    // (FlashPaintSurface creates VideoView). Register all known tables once, up front.
    static std::once_flag once;
    std::call_once(once, [env]() {
      for (const char* name : {"com.adobe.flashplayer.FlashPaintSurface",
                               "com.adobe.flashruntime.shared.VideoView"}) {
        jclass k = java::LoadPluginClass(env, name);
        if (k) {
          RegisterFlashNatives(env, k, name);
          env->DeleteLocalRef(k);
        }
        CheckAndClearException(env, "register Flash natives");
      }
    });
  }
  return c;
}

void anp_system_setPowerState(NPP, ANPPowerState state) {
  java::SetKeepScreenOn(state == kScreenOn_ANPPowerState);
}

// ------------------------------------------------------------------------- window ---------
void anp_window_setVisibleRects(NPP, const ANPRectI[], int32_t) {}
void anp_window_clearVisibleRects(NPP) {}
void anp_window_showKeyboard(NPP npp, bool value) {
  Instance* inst = FromNPP(npp);
  LOGI("showKeyboard #%d %d", inst ? inst->id : -1, value);
  if (!value) NoteTextFieldBlurred();
  if (inst) java::ShowKeyboard(inst->id, value);
}

// Full screen follows Gecko's sequence exactly, synchronously inside Flash's call: fetch the
// plugin's Java view (FlashPaintSurface), hand it to the UI thread (asynchronous; never wait
// for the UI from here) and deliver the enter/exit lifecycle event before returning. Flash
// waits, without a timeout, for that lifecycle event right after this call returns; deferring
// it to a queued task deadlocks the plugin thread (frozen game).
void EnterFullScreenNow(int id) {
  Instance* i = FindInstance(id);
  if (!i || i->fullScreen) return;
  jobject view = nullptr;
  if (PluginFuncs().getvalue)
    PluginFuncs().getvalue(&i->npp, static_cast<NPPVariable>(kJavaSurface_ANPGetValue), &view);
  JNIEnv* env = GetEnv();
  if (i->fullScreenView) env->DeleteGlobalRef(i->fullScreenView);
  i->fullScreenView = view ? env->NewGlobalRef(view) : nullptr;
  LOGI("full screen #%d: plugin view %p", id, view);
  i->fullScreen = true;
  java::EnterFullScreen(id, i->fullScreenView);  // posts to the UI thread
  HostSendLifecycle(id, kEnterFullScreen_ANPLifecycleAction);
#ifndef NDEBUG
  // Debug (Flash 16.1.115): the surface size Flash's nativeSurfaceChanged insists on.
  if (auto* pdata = static_cast<uint8_t*>(i->npp.pdata)) {
    auto rd = [](const void* p, uint32_t off) {
      return *reinterpret_cast<uint8_t* const*>(static_cast<const uint8_t*>(p) + off);
    };
    uint8_t* r5 = rd(pdata, 0xc);
    uint8_t* a = r5 ? rd(r5, 0x3c) : nullptr;
    uint8_t* obj = a ? rd(a, 0x248) : nullptr;
    uint8_t* s = obj ? rd(obj, 0x1c) : nullptr;
    if (s) {
      LOGI("full screen #%d: Flash expects a %dx%d surface", id,
           *reinterpret_cast<int*>(s + 0x9d0), *reinterpret_cast<int*>(s + 0x9d4));
    }
  }
#endif
}

void anp_window_requestFullScreen(NPP npp) {
  Instance* inst = FromNPP(npp);
  LOGI("requestFullScreen #%d", inst ? inst->id : -1);
  if (!inst || inst->fullScreen) return;
  int id = inst->id;
  if (IsPluginThread()) EnterFullScreenNow(id);
  else PostToPluginThread([id]() { EnterFullScreenNow(id); });
}

void anp_window_exitFullScreen(NPP npp) {
  LOGI("exitFullScreen requested by Flash");
  if (Instance* inst = FromNPP(npp)) {
    int id = inst->id;
    if (IsPluginThread()) HostExitFullScreen(id);
    else PostToPluginThread([id]() { HostExitFullScreen(id); });
  }
}

void anp_window_requestCenterFitZoom(NPP) {}

ANPRectI anp_window_visibleRect(NPP npp) {
  ANPRectI r{0, 0, 0, 0};
  if (Instance* inst = FromNPP(npp)) {
    r.right = inst->width;
    r.bottom = inst->height;
  }
  return r;
}

void anp_window_requestFullScreenOrientation(NPP npp, ANPScreenOrientation o) {
  LOGI("requestFullScreenOrientation %d", static_cast<int>(o));
  if (Instance* inst = FromNPP(npp)) {
    inst->fullScreenOrientation = o;
    java::SetFullScreenOrientation(inst->id, o);
  }
}

// ------------------------------------------------------------------ native window ---------
ANPNativeWindow anp_nativewindow_acquire(NPP npp) {
  Instance* inst = FromNPP(npp);
  if (!inst) return nullptr;
  LOGI("acquireNativeWindow #%d -> %p (%dx%d)", inst->id, inst->window, inst->width, inst->height);
  return inst->window;
}

void anp_nativewindow_invert(NPP npp, bool inverted) {
  LOGI("invertPluginContent(%d)", inverted);
  if (Instance* inst = FromNPP(npp)) java::SetContentInverted(inst->id, inverted);
}

// ------------------------------------------------------------------------- audio ----------
// ------------------------------------------------------------------------- video ----------
// Flash 16 refuses to initialize without ANPVideoInterfaceV1 (hardware video overlay windows).
// Hardware decoding needs the private stagefright API we stub out, so Flash should not end up
// using these windows; they are backed by a SurfaceTexture (see FlashNative.createVideoSurface).
ANPNativeWindow anp_video_acquireNativeWindow(NPP npp) {
  Instance* inst = FromNPP(npp);
  if (!inst) return nullptr;
  ANativeWindow* w = java::CreateVideoWindow(inst->id);
  LOGI("video acquireNativeWindow -> %p", w);
  return w;
}

void anp_video_setWindowDimensions(NPP npp, const ANPNativeWindow window, const ANPRectF* r) {
  Instance* inst = FromNPP(npp);
  if (inst && r) java::SetVideoRect(inst->id, window, r->left, r->top, r->right, r->bottom);
}

void anp_video_releaseNativeWindow(NPP npp, ANPNativeWindow window) {
  Instance* inst = FromNPP(npp);
  if (inst) java::ReleaseVideoWindow(inst->id, window);
}

void anp_video_setFramerateCallback(NPP, const ANPNativeWindow, ANPVideoFrameCallbackProc) {}

// Pull model, as in Gecko's ANPAudio.cpp: a thread asks Flash for more PCM, then blocks in
// android.media.AudioTrack.write(). AudioTrack (not AAudio) keeps Android 7.0+ support.
}  // namespace
}  // namespace fh

struct ANPAudioTrack {
  jobject track = nullptr;  // global ref to android.media.AudioTrack
  uint32_t rate = 44100;
  int channels = 2;
  ANPSampleFormat format = kPCM16Bit_ANPSampleFormat;
  ANPAudioCallbackProc proc = nullptr;
  void* user = nullptr;
  uint32_t bufferBytes = 0;
  std::mutex lock;
  std::atomic<bool> keepGoing{false};
  std::atomic<bool> stopped{true};
  bool threadRunning = false;  // guarded by lock
  bool deleted = false;        // guarded by lock
};

namespace fh {
namespace {

// android.media.AudioTrack constants
constexpr int kStreamMusic = 3, kChannelOutMono = 4, kChannelOutStereo = 12, kPcm16 = 2,
              kPcm8 = 3, kModeStream = 1, kStateUninitialized = 0;

struct AudioJni {
  jclass cls = nullptr;
  jmethodID ctor, getMinBufferSize, play, pause, stop, release, write, getState;
  bool Init(JNIEnv* env) {
    if (cls) return true;
    jclass c = env->FindClass("android/media/AudioTrack");
    if (!c) return false;
    cls = static_cast<jclass>(env->NewGlobalRef(c));
    env->DeleteLocalRef(c);
    ctor = env->GetMethodID(cls, "<init>", "(IIIIII)V");
    getMinBufferSize = env->GetStaticMethodID(cls, "getMinBufferSize", "(III)I");
    play = env->GetMethodID(cls, "play", "()V");
    pause = env->GetMethodID(cls, "pause", "()V");
    stop = env->GetMethodID(cls, "stop", "()V");
    release = env->GetMethodID(cls, "release", "()V");
    write = env->GetMethodID(cls, "write", "([BII)I");
    getState = env->GetMethodID(cls, "getState", "()I");
    return !CheckAndClearException(env, "AudioTrack JNI init");
  }
} g_at;

void DestroyTrack(JNIEnv* env, ANPAudioTrack* t) {
  if (t->track) {
    env->CallVoidMethod(t->track, g_at.release);
    CheckAndClearException(env, "AudioTrack.release");
    env->DeleteGlobalRef(t->track);
  }
  delete t;
}

void AudioThread(ANPAudioTrack* t) {
  // Feeding the AudioTrack late is audible: run at Android's audio priority.
  pthread_setname_np(pthread_self(), "FlashAudio");
  setpriority(PRIO_PROCESS, 0, -16);  // ANDROID_PRIORITY_AUDIO
  JNIEnv* env = nullptr;
  if (GetVM()->AttachCurrentThread(&env, nullptr) != JNI_OK) return;
  jbyteArray jbuf = env->NewByteArray(static_cast<jsize>(t->bufferBytes));
  std::vector<uint8_t> buf(t->bufferBytes);
  ANPAudioBuffer ab{};
  ab.channelCount = t->channels;
  ab.format = t->format;
  ab.bufferData = buf.data();
  for (;;) {
    // Never hold t->lock while calling into Flash: proc takes Flash's sound mutex, and the plugin
    // thread calls deleteTrack/start/stop while holding that same mutex. Holding t->lock here
    // deadlocked both threads (game froze with a red box when closing tabs with sound playing).
    // Same as Gecko's ANPAudio: only the keepGoing flag is checked around the callback.
    if (!t->keepGoing) break;
    ab.size = t->bufferBytes;
    t->proc(kMoreData_ANPAudioEvent, t->user, &ab);
    if (!t->keepGoing) break;
    if (ab.size == 0 || ab.size > t->bufferBytes) {
      usleep(5000);
      continue;
    }
    env->SetByteArrayRegion(jbuf, 0, static_cast<jsize>(ab.size),
                            reinterpret_cast<const jbyte*>(buf.data()));
    jint off = 0;
    while (off < static_cast<jint>(ab.size) && t->keepGoing) {
      jint n = env->CallIntMethod(t->track, g_at.write, jbuf, off,
                                  static_cast<jint>(ab.size) - off);
      if (CheckAndClearException(env, "AudioTrack.write") || n <= 0) {
        usleep(10000);  // stopped/paused or error: don't spin
        break;
      }
      off += n;
    }
  }
  env->DeleteLocalRef(jbuf);
  bool destroy;
  {
    std::lock_guard<std::mutex> lock(t->lock);
    t->threadRunning = false;
    destroy = t->deleted;
  }
  if (destroy) DestroyTrack(env, t);
  GetVM()->DetachCurrentThread();
}

ANPAudioTrack* anp_audio_newTrack(uint32_t sampleRate, ANPSampleFormat format, int channelCount,
                                  ANPAudioCallbackProc proc, void* user) {
  JNIEnv* env = GetEnv();
  if (!env || !g_at.Init(env)) return nullptr;
  int ch = channelCount == 1 ? 1 : 2;
  bool pcm8 = format == kPCM8Bit_ANPSampleFormat;
  int jch = ch == 1 ? kChannelOutMono : kChannelOutStereo;
  int jfmt = pcm8 ? kPcm8 : kPcm16;
  int bytesPerFrame = ch * (pcm8 ? 1 : 2);
  uint32_t pull = sampleRate * bytesPerFrame / 10;  // ~100 ms per pull
  jint minBuf = env->CallStaticIntMethod(g_at.cls, g_at.getMinBufferSize,
                                         static_cast<jint>(sampleRate), jch, jfmt);
  jint bufSize = std::max<jint>(minBuf > 0 ? minBuf : 0, static_cast<jint>(pull * 2));
  jobject obj = env->NewObject(g_at.cls, g_at.ctor, kStreamMusic, static_cast<jint>(sampleRate),
                               jch, jfmt, bufSize, kModeStream);
  if (CheckAndClearException(env, "new AudioTrack") || !obj) return nullptr;
  jint state = env->CallIntMethod(obj, g_at.getState);
  if (CheckAndClearException(env, "AudioTrack.getState") || state == kStateUninitialized) {
    env->DeleteLocalRef(obj);
    return nullptr;
  }
  auto* t = new ANPAudioTrack();
  t->track = env->NewGlobalRef(obj);
  env->DeleteLocalRef(obj);
  t->rate = sampleRate;
  t->channels = ch;
  t->format = pcm8 ? kPCM8Bit_ANPSampleFormat : kPCM16Bit_ANPSampleFormat;
  t->proc = proc;
  t->user = user;
  t->bufferBytes = pull;
  LOGI("audio track %p: %u Hz, %d ch, %d-bit", t, sampleRate, ch, pcm8 ? 8 : 16);
  return t;
}

void anp_audio_deleteTrack(ANPAudioTrack* t) {
  if (!t) return;
  bool destroyNow;
  {
    std::lock_guard<std::mutex> lock(t->lock);
    t->keepGoing = false;
    t->deleted = true;
    destroyNow = !t->threadRunning;
  }
  JNIEnv* env = GetEnv();
  env->CallVoidMethod(t->track, g_at.stop);  // unblocks a pending write()
  CheckAndClearException(env, "AudioTrack.stop");
  if (destroyNow) DestroyTrack(env, t);
}

void anp_audio_start(ANPAudioTrack* t) {
  if (!t) return;
  JNIEnv* env = GetEnv();
  env->CallVoidMethod(t->track, g_at.play);
  if (CheckAndClearException(env, "AudioTrack.play")) return;
  t->stopped = false;
  std::lock_guard<std::mutex> lock(t->lock);
  if (!t->threadRunning) {
    t->keepGoing = true;
    t->threadRunning = true;
    std::thread(AudioThread, t).detach();
  }
}

void anp_audio_pause(ANPAudioTrack* t) {
  if (!t) return;
  JNIEnv* env = GetEnv();
  env->CallVoidMethod(t->track, g_at.pause);
  CheckAndClearException(env, "AudioTrack.pause");
}

void anp_audio_stop(ANPAudioTrack* t) {
  if (!t) return;
  t->stopped = true;
  JNIEnv* env = GetEnv();
  env->CallVoidMethod(t->track, g_at.stop);
  CheckAndClearException(env, "AudioTrack.stop");
}

bool anp_audio_isStopped(ANPAudioTrack* t) { return !t || t->stopped; }

uint32_t anp_audio_trackLatency(ANPAudioTrack*) { return 100; }  // ms, same as Gecko

// Interfaces Firefox also handed out but which belong to the bitmap/surface drawing models
// Flash 11+ does not use. Flash's NP_Initialize insists on getting them, so fill every
// function slot with a stub that logs once and returns 0/NULL/false.
// One distinct stub per (interface, slot) so the log says exactly what Flash called.
const char* const kStubIfaceNames[] = {"typeface", "paint", "canvas", "surface"};

template <int I, int N>
int AnpStub() {
  static std::atomic<bool> logged{false};
  if (!logged.exchange(true))
    LOGW("Flash called unimplemented ANP %s function #%d (returns 0)", kStubIfaceNames[I], N);
  return 0;
}

template <int I, int... N>
void* const* StubTable(std::integer_sequence<int, N...>) {
  static void* const table[] = {reinterpret_cast<void*>(&AnpStub<I, N>)...};
  return table;
}

template <typename T, int I>
NPError FillWithStubs(void* result) {
  auto* iface = static_cast<ANPInterface*>(result);
  size_t size = iface->inSize ? std::min<size_t>(iface->inSize, sizeof(T)) : sizeof(T);
  auto** slots = reinterpret_cast<void**>(reinterpret_cast<char*>(result) + sizeof(ANPInterface));
  size_t n = std::min<size_t>((size - sizeof(ANPInterface)) / sizeof(void*), 32);
  void* const* table = StubTable<I>(std::make_integer_sequence<int, 32>{});
  for (size_t k = 0; k < n; ++k) slots[k] = table[k];
  LOGD("ANP %s interface: %zu stub slots", kStubIfaceNames[I], n);
  return NPERR_NO_ERROR;
}

template <typename T>
bool CheckSize(void* result, const char* what) {
  // Flash fills in inSize before asking; refuse if it expects a bigger struct than ours.
  auto* i = static_cast<ANPInterface*>(result);
  if (i->inSize < sizeof(T)) {
    LOGW("%s: plugin struct size %u < ours %zu", what, i->inSize, sizeof(T));
    return false;
  }
  return true;
}

}  // namespace

NPError AnpGetValue(NPP npp, int variable, void* result, bool* handled) {
  *handled = true;
  switch (variable) {
    case kLogInterfaceV0_ANPGetValue: {
      auto* i = static_cast<ANPLogInterfaceV0*>(result);
      i->log = anp_log;
      return NPERR_NO_ERROR;
    }
    case kAudioTrackInterfaceV0_ANPGetValue:
    case kAudioTrackInterfaceV1_ANPGetValue: {
      auto* i = static_cast<ANPAudioTrackInterfaceV1*>(result);
      i->newTrack = anp_audio_newTrack;
      i->deleteTrack = anp_audio_deleteTrack;
      i->start = anp_audio_start;
      i->pause = anp_audio_pause;
      i->stop = anp_audio_stop;
      i->isStopped = anp_audio_isStopped;
      if (variable == kAudioTrackInterfaceV1_ANPGetValue &&
          CheckSize<ANPAudioTrackInterfaceV1>(result, "audio v1"))
        i->trackLatency = anp_audio_trackLatency;
      return NPERR_NO_ERROR;
    }
    case kEventInterfaceV0_ANPGetValue: {
      static_cast<ANPEventInterfaceV0*>(result)->postEvent = anp_event_postEvent;
      return NPERR_NO_ERROR;
    }
    case kSystemInterfaceV1_ANPGetValue: {
      auto* i = static_cast<ANPSystemInterfaceV1*>(result);
      i->getApplicationDataDirectory = anp_system_getApplicationDataDirectoryV1;
      i->loadJavaClass = anp_system_loadJavaClass;
      i->setPowerState = anp_system_setPowerState;
      return NPERR_NO_ERROR;
    }
    case kSystemInterfaceV2_ANPGetValue: {
      auto* i = static_cast<ANPSystemInterfaceV2*>(result);
      i->getApplicationDataDirectory = anp_system_getApplicationDataDirectoryV2;
      i->loadJavaClass = anp_system_loadJavaClass;
      i->setPowerState = anp_system_setPowerState;
      return NPERR_NO_ERROR;
    }
    case kWindowInterfaceV0_ANPGetValue:
    case kWindowInterfaceV2_ANPGetValue: {
      auto* i = static_cast<ANPWindowInterfaceV2*>(result);
      i->setVisibleRects = anp_window_setVisibleRects;
      i->clearVisibleRects = anp_window_clearVisibleRects;
      i->showKeyboard = anp_window_showKeyboard;
      i->requestFullScreen = anp_window_requestFullScreen;
      i->exitFullScreen = anp_window_exitFullScreen;
      i->requestCenterFitZoom = anp_window_requestCenterFitZoom;
      if (variable == kWindowInterfaceV2_ANPGetValue &&
          CheckSize<ANPWindowInterfaceV2>(result, "window v2")) {
        i->visibleRect = anp_window_visibleRect;
        i->requestFullScreenOrientation = anp_window_requestFullScreenOrientation;
      }
      return NPERR_NO_ERROR;
    }
    case kNativeWindowInterfaceV0_ANPGetValue: {
      auto* i = static_cast<ANPNativeWindowInterfaceV0*>(result);
      i->acquireNativeWindow = anp_nativewindow_acquire;
      i->invertPluginContent = anp_nativewindow_invert;
      return NPERR_NO_ERROR;
    }
    case kVideoInterfaceV1_ANPGetValue: {
      auto* i = static_cast<ANPVideoInterfaceV1*>(result);
      i->acquireNativeWindow = anp_video_acquireNativeWindow;
      i->setWindowDimensions = anp_video_setWindowDimensions;
      i->releaseNativeWindow = anp_video_releaseNativeWindow;
      i->setFramerateCallback = anp_video_setFramerateCallback;
      return NPERR_NO_ERROR;
    }
    case kJavaContext_ANPGetValue: {
      jobject ctx = java::GetContext(GetEnv());
      if (!ctx) return NPERR_GENERIC_ERROR;
      *static_cast<jobject*>(result) = ctx;
      return NPERR_NO_ERROR;
    }
    case kTypefaceInterfaceV0_ANPGetValue:
      return InitTypefaceInterface(result);
    case kPaintInterfaceV0_ANPGetValue:
      return InitPaintInterface(result);
    case kCanvasInterfaceV0_ANPGetValue:
      return InitCanvasInterface(result);
    case kSurfaceInterfaceV0_ANPGetValue: {
      auto* i = static_cast<ANPSurfaceInterfaceV0*>(result);
      i->lock = anp_surface_lock;
      i->unlock = anp_surface_unlock;
      return NPERR_NO_ERROR;
    }
    case kSupportedDrawingModel_ANPGetValue:
    case kBitmapInterfaceV0_ANPGetValue:
    case kMatrixInterfaceV0_ANPGetValue:
    case kPathInterfaceV0_ANPGetValue:
    case kSystemInterfaceV0_ANPGetValue:
    case kOpenGLInterfaceV0_ANPGetValue:
    case kWindowInterfaceV1_ANPGetValue:
    case kVideoInterfaceV0_ANPGetValue:
      LOGD("ANP interface %d refused", variable);
      return NPERR_GENERIC_ERROR;
    default:
      *handled = false;
      return NPERR_GENERIC_ERROR;
  }
}

}  // namespace fh
