// Private pthread TLS key namespace for Flash.
//
// 2012-era bionic never handed key 0 to apps and Flash's code treats 0 as "no key". Modern
// bionic does return small keys (0, 1, ...) and other libraries in the process (ART, WebView)
// own them. When Flash calls pthread_getspecific() with a key it never created (0), it gets
// another library's per-thread data and crashes dereferencing it as its own "current player"
// (the Empires & Allies crash, also seen in Firefox 55). Here Flash sees keys 1..N that map to
// real keys it created itself; unknown keys read as NULL, which Flash handles.
#include "common.h"

#include <errno.h>
#include <pthread.h>

#include <atomic>
#include <mutex>

namespace fh {
namespace {

constexpr int kMaxKeys = 256;
std::mutex g_mu;
pthread_key_t g_real[kMaxKeys];
std::atomic<bool> g_valid[kMaxKeys];
int g_count = 0;

bool Lookup(pthread_key_t flashKey, pthread_key_t* real) {
  unsigned idx = static_cast<unsigned>(flashKey) - 1u;
  if (idx >= static_cast<unsigned>(kMaxKeys) || !g_valid[idx].load(std::memory_order_acquire))
    return false;
  *real = g_real[idx];
  return true;
}

void LogBadKey(const char* fn, pthread_key_t k) {
  static std::atomic<int> n{0};
  if (n.fetch_add(1) < 5) LOGW("Flash %s(key %d): key not created by Flash -> safe default", fn, k);
}

}  // namespace

extern "C" int fh_pthread_key_create(pthread_key_t* out, void (*dtor)(void*)) {
  pthread_key_t real;
  int r = pthread_key_create(&real, dtor);
  if (r != 0) return r;
  std::lock_guard<std::mutex> lock(g_mu);
  if (g_count >= kMaxKeys) {
    pthread_key_delete(real);
    return EAGAIN;
  }
  int idx = g_count++;
  g_real[idx] = real;
  g_valid[idx].store(true, std::memory_order_release);
  *out = static_cast<pthread_key_t>(idx + 1);
  LOGD("Flash pthread_key_create -> %d (real %d)", idx + 1, real);
  return 0;
}

extern "C" int fh_pthread_key_delete(pthread_key_t k) {
  pthread_key_t real;
  if (!Lookup(k, &real)) {
    LogBadKey("pthread_key_delete", k);
    return EINVAL;
  }
  g_valid[k - 1].store(false, std::memory_order_release);
  return pthread_key_delete(real);
}

extern "C" void* fh_pthread_getspecific(pthread_key_t k) {
  pthread_key_t real;
  if (!Lookup(k, &real)) {
    LogBadKey("pthread_getspecific", k);
    return nullptr;
  }
  return pthread_getspecific(real);
}

extern "C" int fh_pthread_setspecific(pthread_key_t k, const void* v) {
  pthread_key_t real;
  if (!Lookup(k, &real)) {
    LogBadKey("pthread_setspecific", k);
    return EINVAL;
  }
  return pthread_setspecific(real, v);
}

}  // namespace fh
