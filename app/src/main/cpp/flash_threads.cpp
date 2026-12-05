// Thread and signal imports of libflashplayer.so.
//
// - Thread stacks: Flash sizes its worker threads for 2012-era devices. Deep ActionScript
//   recursion, XML parsing and the JIT run on those stacks, and a stack overflow is a hard
//   crash, so every Flash thread gets at least kMinStack.
// - Signals: Flash may install its own SIGSEGV/SIGBUS/SIGILL handlers; they are logged (debug)
//   and passed through unchanged.
#include "common.h"

#include <pthread.h>
#include <signal.h>
#include <string.h>

namespace {

constexpr size_t kMinStack = 1024 * 1024;

}  // namespace

extern "C" int fh_pthread_attr_setstacksize(pthread_attr_t* attr, size_t size) {
  if (size < kMinStack) {
#ifndef NDEBUG
    LOGD("Flash thread stack %zu KB -> %zu KB", size / 1024, kMinStack / 1024);
#endif
    size = kMinStack;
  }
  return pthread_attr_setstacksize(attr, size);
}

extern "C" int fh_pthread_create(pthread_t* thread, const pthread_attr_t* attr,
                                 void* (*start)(void*), void* arg) {
  if (attr) {
    size_t size = 0;
    void* addr = nullptr;
    // Raise small stacks, but leave caller-provided stack memory alone.
    if (pthread_attr_getstack(attr, &addr, &size) == 0 && addr == nullptr &&
        pthread_attr_getstacksize(attr, &size) == 0 && size < kMinStack) {
      pthread_attr_t copy = *attr;
      pthread_attr_setstacksize(&copy, kMinStack);
      return pthread_create(thread, &copy, start, arg);
    }
  }
  return pthread_create(thread, attr, start, arg);
}

extern "C" int fh_sigaction(int sig, const struct sigaction* act, struct sigaction* old) {
#ifndef NDEBUG
  if (act && (sig == SIGSEGV || sig == SIGBUS || sig == SIGILL || sig == SIGFPE)) {
    LOGD("Flash installs a handler for signal %d", sig);
  }
#endif
  return sigaction(sig, act, old);
}
