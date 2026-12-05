// Debug aid: on a fatal signal, log the fault relative to libflashplayer.so and the memory
// map around the fault address, then hand over to the previous handler (debuggerd).
#include "common.h"
#include "elf_loader.h"

#include <fcntl.h>
#include <pthread.h>

#include <algorithm>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <ucontext.h>
#include <unistd.h>

namespace fh {
namespace {

const ElfImage* g_img = nullptr;
struct sigaction g_old[32];
char g_reportPath[512];  // $FLASHHOST_CRASH_FILE, read at install time (getenv is not signal-safe)

// Leaves a one-line report for the app to show after it restarts.
void WriteCrashReport(int sig, uintptr_t pc, uintptr_t lr) {
  if (!g_reportPath[0]) return;
  char line[160];
  uintptr_t base = ElfBase(g_img);
  bool inFlash = ElfContains(g_img, reinterpret_cast<void*>(pc));
  int n = inFlash ? snprintf(line, sizeof(line), "signal %d in libflashplayer.so+0x%lx (lr +0x%lx)\n",
                             sig, static_cast<unsigned long>(pc - base),
                             static_cast<unsigned long>(lr - base))
                  : snprintf(line, sizeof(line), "signal %d at pc 0x%08lx (outside Flash)\n", sig,
                             static_cast<unsigned long>(pc));
  int fd = open(g_reportPath, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0600);
  if (fd < 0) return;
  if (n > 0) write(fd, line, static_cast<size_t>(std::min<int>(n, sizeof(line) - 1)));
  close(fd);
}

void DumpMapsNear(uintptr_t addr) {
  int fd = open("/proc/self/maps", O_RDONLY | O_CLOEXEC);
  if (fd < 0) return;
  static char buf[1 << 16];
  std::string carry;
  ssize_t n;
  while ((n = read(fd, buf, sizeof(buf))) > 0) {
    carry.append(buf, static_cast<size_t>(n));
    size_t pos;
    while ((pos = carry.find('\n')) != std::string::npos) {
      std::string line = carry.substr(0, pos);
      carry.erase(0, pos + 1);
      unsigned long lo = 0, hi = 0;
      if (sscanf(line.c_str(), "%lx-%lx", &lo, &hi) == 2 &&
          addr + 0x400000 >= lo && addr <= hi + 0x400000) {
        LOGE("  maps: %s%s", line.c_str(), (addr >= lo && addr < hi) ? "   <== fault" : "");
      }
    }
  }
  close(fd);
}

void ChainToOld(int sig, siginfo_t* info, void* ctx) {
  const struct sigaction& old = g_old[sig];
  if (old.sa_flags & SA_SIGINFO) {
    if (old.sa_sigaction) old.sa_sigaction(sig, info, ctx);
  } else if (old.sa_handler != SIG_DFL && old.sa_handler != SIG_IGN && old.sa_handler) {
    old.sa_handler(sig);
  }
}

void Handler(int sig, siginfo_t* info, void* ctx) {
  if (info->si_code <= 0) {  // sent with kill/tkill, not a fault: not ours to report
    ChainToOld(sig, info, ctx);
    return;
  }
  auto* uc = static_cast<ucontext_t*>(ctx);
  uintptr_t pc = uc->uc_mcontext.arm_pc, lr = uc->uc_mcontext.arm_lr;
  uintptr_t base = ElfBase(g_img);
  uintptr_t fault = reinterpret_cast<uintptr_t>(info->si_addr);
  WriteCrashReport(sig, pc, lr);
  LOGE("FATAL signal %d code %d fault=0x%08lx pc=0x%08lx%s lr=0x%08lx%s", sig, info->si_code,
       static_cast<unsigned long>(fault), static_cast<unsigned long>(pc),
       ElfContains(g_img, reinterpret_cast<void*>(pc)) ? " (flash)" : "",
       static_cast<unsigned long>(lr),
       ElfContains(g_img, reinterpret_cast<void*>(lr)) ? " (flash)" : "");
  if (ElfContains(g_img, reinterpret_cast<void*>(pc)))
    LOGE("  libflashplayer.so+0x%lx (lr +0x%lx)", static_cast<unsigned long>(pc - base),
         static_cast<unsigned long>(lr - base));
  // Heuristic backtrace: Flash frames have no unwind info we registered, so scan the stack
  // for words pointing into libflashplayer.so (return addresses).
  uintptr_t sp = uc->uc_mcontext.arm_sp;
  uintptr_t stackTop = sp + 2048 * sizeof(uintptr_t);
  pthread_attr_t attr;
  if (pthread_getattr_np(pthread_self(), &attr) == 0) {
    void* lo = nullptr;
    size_t size = 0;
    if (pthread_attr_getstack(&attr, &lo, &size) == 0 && size)
      stackTop = std::min(stackTop, reinterpret_cast<uintptr_t>(lo) + size);
    pthread_attr_destroy(&attr);
  }
  int found = 0;
  for (int i = 0; sp + (i + 1) * sizeof(uintptr_t) <= stackTop && found < 24; ++i) {
    uintptr_t w = reinterpret_cast<uintptr_t*>(sp)[i];
    if (ElfContains(g_img, reinterpret_cast<void*>(w)) && (w & 1)) {
      LOGE("  stack[%d] libflashplayer.so+0x%lx", i, static_cast<unsigned long>(w - base));
      ++found;
    }
  }
  DumpMapsNear(fault);
  sigaction(sig, &g_old[sig], nullptr);  // re-raise into debuggerd on return
}

}  // namespace

// Debug aid (SIGUSR2 from the plugin-thread watchdog): log where a hung thread is.
void HangHandler(int, siginfo_t*, void* ctx) {
  if (!g_img) return;
  auto* uc = static_cast<ucontext_t*>(ctx);
  uintptr_t base = ElfBase(g_img);
  uintptr_t pc = uc->uc_mcontext.arm_pc, lr = uc->uc_mcontext.arm_lr;
  LOGW("HANG tid %d: pc=0x%08lx%s lr=0x%08lx%s", gettid(), static_cast<unsigned long>(pc),
       ElfContains(g_img, reinterpret_cast<void*>(pc)) ? " (flash)" : "",
       static_cast<unsigned long>(lr),
       ElfContains(g_img, reinterpret_cast<void*>(lr)) ? " (flash)" : "");
  if (ElfContains(g_img, reinterpret_cast<void*>(lr)))
    LOGW("  lr = libflashplayer.so+0x%lx", static_cast<unsigned long>(lr - base));
  uintptr_t sp = uc->uc_mcontext.arm_sp, top = sp + 8192;
  pthread_attr_t attr;
  if (pthread_getattr_np(pthread_self(), &attr) == 0) {
    void* lo = nullptr;
    size_t size = 0;
    if (pthread_attr_getstack(&attr, &lo, &size) == 0 && size)
      top = std::min(top, reinterpret_cast<uintptr_t>(lo) + size);
    pthread_attr_destroy(&attr);
  }
  int found = 0;
  for (uintptr_t p = sp; p + sizeof(uintptr_t) <= top && found < 32; p += sizeof(uintptr_t)) {
    uintptr_t w = *reinterpret_cast<uintptr_t*>(p);
    if ((w & 1) && ElfContains(g_img, reinterpret_cast<void*>(w))) {
      LOGW("  stack +0x%lx", static_cast<unsigned long>(w - base));
      ++found;
    }
  }
}

// Debug aid: log Flash return addresses found on the current thread's stack.
void LogFlashBacktrace(const char* what) {
  if (!g_img) return;
  uintptr_t base = ElfBase(g_img);
  uintptr_t ra = reinterpret_cast<uintptr_t>(__builtin_return_address(0));
  uintptr_t sp = reinterpret_cast<uintptr_t>(__builtin_frame_address(0));
  uintptr_t top = sp + 4096;
  pthread_attr_t attr;
  if (pthread_getattr_np(pthread_self(), &attr) == 0) {
    void* lo = nullptr;
    size_t size = 0;
    if (pthread_attr_getstack(&attr, &lo, &size) == 0 && size)
      top = std::min(top, reinterpret_cast<uintptr_t>(lo) + size);
    pthread_attr_destroy(&attr);
  }
  std::string out;
  int found = 0;
  for (uintptr_t p = sp; p + sizeof(uintptr_t) <= top && found < 16; p += sizeof(uintptr_t)) {
    uintptr_t w = *reinterpret_cast<uintptr_t*>(p);
    if ((w & 1) && ElfContains(g_img, reinterpret_cast<void*>(w))) {
      char buf[16];
      snprintf(buf, sizeof(buf), " +%lx", static_cast<unsigned long>(w - base));
      out += buf;
      ++found;
    }
  }
  LOGI("%s backtrace (ra %p):%s", what, reinterpret_cast<void*>(ra), out.c_str());
}

void InstallCrashHandler(const ElfImage* image) {
  g_img = image;
  if (const char* path = getenv("FLASHHOST_CRASH_FILE")) {
    strncpy(g_reportPath, path, sizeof(g_reportPath) - 1);
  }
  struct sigaction sa;
  memset(&sa, 0, sizeof(sa));
  sa.sa_sigaction = Handler;
  sa.sa_flags = SA_SIGINFO | SA_ONSTACK;
  sigemptyset(&sa.sa_mask);
  for (int sig : {SIGSEGV, SIGBUS, SIGILL}) sigaction(sig, &sa, &g_old[sig]);
#ifndef NDEBUG
  struct sigaction hang;
  memset(&hang, 0, sizeof(hang));
  hang.sa_sigaction = HangHandler;
  hang.sa_flags = SA_SIGINFO | SA_RESTART;
  sigemptyset(&hang.sa_mask);
  sigaction(SIGUSR2, &hang, nullptr);
#endif
}

}  // namespace fh
