#include "symbol_resolver.h"

#include "common.h"
#include "elf_loader.h"

#include <EGL/egl.h>
#include <android/native_window.h>
#include <dlfcn.h>
#include <pthread.h>
#include <signal.h>
#include <time.h>
#include <errno.h>
#include <sys/mman.h>
#include <string.h>

#include <array>
#include <atomic>
#include <mutex>
#include <unordered_map>
#include <utility>

namespace fh {
namespace {

ElfImage* g_flashImage = nullptr;
// Fake handle returned to Flash for dlopen("libflashplayer.so").
char g_flashHandleTag;
void* const kFlashHandle = &g_flashHandleTag;

thread_local const char* t_dlError = nullptr;

// Libraries Flash may try to dlopen() itself that are private (or carry text relocations).
// Returning NULL makes Flash fall back (hardware video off), exactly like Firefox 55 did.
const char* const kBlockedLibs[] = {
    "libysshared.so",       "libstagefright_honeycomb.so", "libstagefright_froyo.so",
    "libstagefright.so",    "libutils.so",                 "libui.so",
    "libgui.so",            "libcutils.so",                "libmedia.so",
    "libbinder.so",         "libandroid_runtime.so",       "libTIPVR2DBLT.so",
    "libOMX.TI.DUCATI1.VIDEO.DECODER.so",
};

const char* BaseName(const char* path) {
  const char* s = strrchr(path, '/');
  return s ? s + 1 : path;
}

bool IsBlocked(const char* name) {
  const char* b = BaseName(name);
  for (const char* lib : kBlockedLibs)
    if (strcmp(b, lib) == 0) return true;
  return false;
}

// ---- wrappers installed in Flash's GOT for dlopen/dlsym/dlclose/dlerror ----------------
extern "C" void* fh_dlopen(const char* filename, int flags) {
  if (filename) {
    if (strcmp(BaseName(filename), "libflashplayer.so") == 0) return kFlashHandle;
    if (IsBlocked(filename)) {
      LOGI("Flash dlopen(%s) -> blocked (private/unsupported library)", filename);
      t_dlError = "library blocked by FlashHost";
      return nullptr;
    }
  }
  void* h = dlopen(filename, flags);
  LOGD("Flash dlopen(%s) -> %p", filename ? filename : "(null)", h);
  return h;
}

// ---- ANativeWindow wrappers (Flash renders in software through these) -----------------------
extern "C" int32_t fh_ANativeWindow_setBuffersGeometry(ANativeWindow* w, int32_t width,
                                                       int32_t height, int32_t format) {
  int32_t r = ANativeWindow_setBuffersGeometry(w, width, height, format);
  LOGI("Flash setBuffersGeometry(%p, %dx%d, fmt %d) -> %d", w, width, height, format, r);
  return r;
}

extern "C" int32_t fh_ANativeWindow_lock(ANativeWindow* w, ANativeWindow_Buffer* b, ARect* dirty) {
  int32_t r = ANativeWindow_lock(w, b, dirty);
  static std::atomic<int> n{0};
  if (r != 0) LOGW("Flash ANativeWindow_lock(%p) failed: %d", w, r);
  else if (++n == 1) LOGI("Flash first ANativeWindow_lock: %dx%d stride %d fmt %d", b->width,
                          b->height, b->stride, b->format);
  return r;
}

extern "C" int32_t fh_ANativeWindow_unlockAndPost(ANativeWindow* w) {
  static std::atomic<int> n{0};
  int32_t r = ANativeWindow_unlockAndPost(w);
  int c = ++n;
  if (r != 0) LOGW("Flash unlockAndPost failed: %d", r);
  else if (c <= 3) LOGI("Flash posted %d frames", c);
  // Frame rate over 5 s windows (frames posted to the screen, all instances). Cheap enough to
  // keep in release builds; useful when checking performance on a device.
  {
  static int64_t windowStart = 0;
  static int windowFrames = 0;
  timespec ts;
  clock_gettime(CLOCK_MONOTONIC, &ts);
  int64_t now = ts.tv_sec * 1000LL + ts.tv_nsec / 1000000;
  if (windowStart == 0) windowStart = now;
  ++windowFrames;
  if (now - windowStart >= 5000) {
    LOGI("Flash fps: %.1f", windowFrames * 1000.0 / (now - windowStart));
    windowStart = now;
    windowFrames = 0;
  }
  }
  return r;
}

extern "C" void* fh_dlsym(void* handle, const char* symbol) {
  if (symbol && strncmp(symbol, "ANativeWindow_", 14) == 0) {
    if (!strcmp(symbol, "ANativeWindow_lock")) return reinterpret_cast<void*>(&fh_ANativeWindow_lock);
    if (!strcmp(symbol, "ANativeWindow_unlockAndPost"))
      return reinterpret_cast<void*>(&fh_ANativeWindow_unlockAndPost);
    if (!strcmp(symbol, "ANativeWindow_setBuffersGeometry"))
      return reinterpret_cast<void*>(&fh_ANativeWindow_setBuffersGeometry);
  }
  if (handle == kFlashHandle) {
    void* p = ElfFindSymbol(g_flashImage, symbol);
    if (!p) t_dlError = "symbol not found in libflashplayer.so";
    return p;
  }
  if (handle == RTLD_DEFAULT) {
    if (void* p = ElfFindSymbol(g_flashImage, symbol)) return p;
  }
  void* p = dlsym(handle, symbol);
  LOGD("Flash dlsym(%p, %s) -> %p", handle, symbol, p);
  return p;
}

extern "C" int fh_dlclose(void* handle) {
  if (handle == kFlashHandle) return 0;
  return dlclose(handle);
}

// aeabi_div0.S: division helpers that return 0 on division by zero (old ARM semantics).
extern "C" void fh_aeabi_uldivmod();
extern "C" void fh_aeabi_ldivmod();
extern "C" void fh_aeabi_uidiv();
extern "C" void fh_aeabi_uidivmod();
extern "C" void fh_aeabi_idiv();
extern "C" void fh_aeabi_idivmod();

// flash_tls.cpp: private TLS key namespace for Flash.
extern "C" int fh_pthread_key_create(pthread_key_t* out, void (*dtor)(void*));
// flash_threads.cpp
extern "C" int fh_pthread_attr_setstacksize(pthread_attr_t* attr, size_t size);
extern "C" int fh_pthread_create(pthread_t* thread, const pthread_attr_t* attr,
                                 void* (*start)(void*), void* arg);
extern "C" int fh_sigaction(int sig, const struct sigaction* act, struct sigaction* old);

extern "C" int fh_pthread_key_delete(pthread_key_t k);
extern "C" void* fh_pthread_getspecific(pthread_key_t k);
extern "C" int fh_pthread_setspecific(pthread_key_t k, const void* v);

extern "C" char* fh_dlerror() {
  if (t_dlError) {
    const char* e = t_dlError;
    t_dlError = nullptr;
    return const_cast<char*>(e);
  }
  return dlerror();
}

// ---- memory-management wrappers: log failures (AS3 JIT / MMgc diagnostics) ---------------
extern "C" void* fh_mmap(void* addr, size_t len, int prot, int flags, int fd, off_t off) {
  void* r = mmap(addr, len, prot, flags, fd, off);
  if (r == MAP_FAILED) {
    LOGW("Flash mmap(%p, %zu, prot=%d, flags=0x%x) failed: %s", addr, len, prot, flags,
         strerror(errno));
  }
  return r;
}

extern "C" int fh_mprotect(void* addr, size_t len, int prot) {
  int r = mprotect(addr, len, prot);
  if (r != 0) {
    LOGW("Flash mprotect(%p, %zu, prot=%d) failed: %s", addr, len, prot, strerror(errno));
  }
  return r;
}

extern "C" int fh_munmap(void* addr, size_t len) {
  int r = munmap(addr, len);
  if (r != 0) LOGW("Flash munmap(%p, %zu) failed: %s", addr, len, strerror(errno));
  return r;
}

// ---- EGL wrappers: diagnostics for Flash's OpenGL rendering --------------------------------
extern "C" EGLSurface fh_eglCreateWindowSurface(EGLDisplay d, EGLConfig c, EGLNativeWindowType w,
                                                const EGLint* attrs) {
  EGLSurface s = eglCreateWindowSurface(d, c, w, attrs);
  LOGI("Flash eglCreateWindowSurface(win=%p) -> %p (err 0x%x)", w, s, eglGetError());
  return s;
}

extern "C" EGLBoolean fh_eglMakeCurrent(EGLDisplay d, EGLSurface draw, EGLSurface read,
                                        EGLContext ctx) {
  EGLBoolean ok = eglMakeCurrent(d, draw, read, ctx);
  if (!ok) LOGW("Flash eglMakeCurrent(%p, %p) failed: 0x%x", draw, ctx, eglGetError());
  return ok;
}

extern "C" EGLBoolean fh_eglSwapBuffers(EGLDisplay d, EGLSurface s) {
  static std::atomic<int> frames{0};
  EGLBoolean ok = eglSwapBuffers(d, s);
  int n = ++frames;
  if (!ok) LOGW("Flash eglSwapBuffers(%p) failed: 0x%x", s, eglGetError());
  else if (n == 1 || n % 300 == 0) LOGI("Flash eglSwapBuffers: %d frames", n);
  return ok;
}

// ---- stubs for private android:: symbols and anything unresolved -------------------------
constexpr int kMaxStubs = 768;
const char* g_stubNames[kMaxStubs];
std::atomic<bool> g_stubLogged[kMaxStubs];
std::atomic<int> g_stubCount{0};

template <int N>
int StubFn() {
  if (!g_stubLogged[N].exchange(true)) {
    LOGW("Flash called unresolved function %s (stub returns 0)", g_stubNames[N]);
  }
  return 0;
}

template <int... I>
std::array<void*, sizeof...(I)> MakeStubTable(std::integer_sequence<int, I...>) {
  return {{reinterpret_cast<void*>(&StubFn<I>)...}};
}

void* NextStub(const char* name) {
  static const std::array<void*, kMaxStubs> table =
      MakeStubTable(std::make_integer_sequence<int, kMaxStubs>{});
  int idx = g_stubCount.fetch_add(1);
  if (idx >= kMaxStubs) {
    LOGE("out of stub slots for %s", name);
    return table[kMaxStubs - 1];
  }
  g_stubNames[idx] = strdup(name);
  return table[idx];
}

// status_t-returning entry points of private media APIs must FAIL so Flash takes its
// software path instead of using half-constructed stagefright objects.
extern "C" int fh_status_fail() { return -38; /* -ENOSYS, a valid android::status_t error */ }

// android::OMXClient::OMXClient(): its only member is sp<IOMX> mOMX. Flash builds the client on
// the stack, connect() fails, and the destructor path then releases mOMX - so it must be null,
// not stack garbage (crashed at +0x57fa3a with H.264 video SWFs).
extern "C" void* fh_OMXClient_ctor(void* self) {
  if (self) *static_cast<void**>(self) = nullptr;
  return self;
}

const char* g_mimeVideoAvc = "video/avc";
const char* g_mimeAudioAac = "audio/mp4a-latm";
alignas(16) uint8_t g_zeroData[4096];

void* PrivateAndroidSymbol(const char* name, bool isFunction) {
  if (strcmp(name, "_ZN7android24MEDIA_MIMETYPE_VIDEO_AVCE") == 0) return &g_mimeVideoAvc;
  if (strcmp(name, "_ZN7android24MEDIA_MIMETYPE_AUDIO_AACE") == 0) return &g_mimeAudioAac;
  if (!isFunction) return g_zeroData;
  if (strcmp(name, "_ZN7android9OMXClientC1Ev") == 0)
    return reinterpret_cast<void*>(&fh_OMXClient_ctor);
  if (strstr(name, "OMXClient7connect") || strstr(name, "QueryCodecs"))
    return reinterpret_cast<void*>(&fh_status_fail);
  return NextStub(name);
}

struct SystemLibs {
  std::vector<std::pair<const char*, void*>> handles;
  SystemLibs() {
    // Only NDK-public libraries (always loadable by apps). The private ones Flash lists in
    // DT_NEEDED (libstagefright/libutils/libui) are deliberately skipped.
    static const char* const kLibs[] = {"libc.so",      "libm.so",   "libdl.so",
                                        "liblog.so",    "libandroid.so", "libEGL.so",
                                        "libGLESv2.so", "libstdc++.so"};
    for (const char* lib : kLibs) {
      void* h = dlopen(lib, RTLD_NOW);
      if (h) handles.emplace_back(lib, h);
      else LOGW("cannot dlopen %s: %s", lib, dlerror());
    }
  }
};

}  // namespace

void SetFlashImage(ElfImage* image) { g_flashImage = image; }
ElfImage* FlashImage() { return g_flashImage; }

void* ResolveFlashImport(const char* name, bool isFunction, bool isWeak) {
  static const std::unordered_map<std::string, void*> kOverrides = {
      {"dlopen", reinterpret_cast<void*>(&fh_dlopen)},
      {"dlsym", reinterpret_cast<void*>(&fh_dlsym)},
      {"dlclose", reinterpret_cast<void*>(&fh_dlclose)},
      {"dlerror", reinterpret_cast<void*>(&fh_dlerror)},
      {"__aeabi_uldivmod", reinterpret_cast<void*>(&fh_aeabi_uldivmod)},
      {"__aeabi_ldivmod", reinterpret_cast<void*>(&fh_aeabi_ldivmod)},
      {"__aeabi_uidiv", reinterpret_cast<void*>(&fh_aeabi_uidiv)},
      {"__aeabi_uidivmod", reinterpret_cast<void*>(&fh_aeabi_uidivmod)},
      {"__aeabi_idiv", reinterpret_cast<void*>(&fh_aeabi_idiv)},
      {"__aeabi_idivmod", reinterpret_cast<void*>(&fh_aeabi_idivmod)},
      {"pthread_key_create", reinterpret_cast<void*>(&fh_pthread_key_create)},
      {"pthread_key_delete", reinterpret_cast<void*>(&fh_pthread_key_delete)},
      {"pthread_getspecific", reinterpret_cast<void*>(&fh_pthread_getspecific)},
      {"pthread_setspecific", reinterpret_cast<void*>(&fh_pthread_setspecific)},
      {"pthread_attr_setstacksize", reinterpret_cast<void*>(&fh_pthread_attr_setstacksize)},
      {"pthread_create", reinterpret_cast<void*>(&fh_pthread_create)},
      {"sigaction", reinterpret_cast<void*>(&fh_sigaction)},
      {"mmap", reinterpret_cast<void*>(&fh_mmap)},
      {"mprotect", reinterpret_cast<void*>(&fh_mprotect)},
      {"munmap", reinterpret_cast<void*>(&fh_munmap)},
      {"eglCreateWindowSurface", reinterpret_cast<void*>(&fh_eglCreateWindowSurface)},
      {"eglMakeCurrent", reinterpret_cast<void*>(&fh_eglMakeCurrent)},
      {"eglSwapBuffers", reinterpret_cast<void*>(&fh_eglSwapBuffers)},
  };
  static SystemLibs sys;

  auto it = kOverrides.find(name);
  if (it != kOverrides.end()) return it->second;

  if (strncmp(name, "_ZN7android", 11) == 0 || strncmp(name, "_ZNK7android", 12) == 0) {
    return PrivateAndroidSymbol(name, isFunction);
  }

  for (auto& lib : sys.handles) {
    if (void* p = dlsym(lib.second, name)) return p;
  }
  if (void* p = LookupCompatShim(name)) {
    LOGI("import %s -> FlashHost compat shim", name);
    return p;
  }
  if (isWeak) return nullptr;
  LOGW("import %s not found anywhere -> %s", name, isFunction ? "logging stub" : "zero block");
  return isFunction ? NextStub(name) : g_zeroData;
}

}  // namespace fh
