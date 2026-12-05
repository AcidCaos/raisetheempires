// Single "plugin thread" task queue, integrated into the Java HandlerThread's Looper.
#include "common.h"

#include <android/looper.h>
#include <pthread.h>
#include <sys/eventfd.h>
#include <sys/resource.h>
#include <signal.h>
#include <sys/syscall.h>
#include <unistd.h>

#include <atomic>

#include <chrono>
#include <condition_variable>
#include <deque>
#include <map>
#include <memory>
#include <mutex>
#include <thread>

namespace fh {
namespace {

std::mutex g_mu;
std::deque<Task> g_queue;
int g_eventFd = -1;
pthread_t g_pluginThread;
bool g_attached = false;
std::atomic<int> g_pluginTid{0};
std::atomic<int64_t> g_taskStartMs{0};  // when the running plugin-thread task started, 0 = idle
std::atomic<int64_t> g_lastTaskEndMs{0};

int64_t NowMs() {
  return std::chrono::duration_cast<std::chrono::milliseconds>(
             std::chrono::steady_clock::now().time_since_epoch()).count();
}

#ifndef NDEBUG
// Debug aid: if one plugin-thread task runs for more than 4 s (a hang, e.g. a deadlock inside
// Flash), signal the thread so crash_handler.cpp logs where it is stuck.
void WatchdogMain() {
  pthread_setname_np(pthread_self(), "FlashWatchdog");
  int64_t reported = 0;
  for (;;) {
    std::this_thread::sleep_for(std::chrono::seconds(1));
    int64_t last = g_lastTaskEndMs.load();
    bool pending;
    {
      std::lock_guard<std::mutex> lock(g_mu);
      pending = !g_queue.empty();
    }
    // Stalled: work is waiting but the thread has not finished a task for 4 s.
    if (pending && last && last != reported && NowMs() - last > 4000) {
      reported = last;
      LOGW("plugin thread made no progress for %lld ms (task running: %s)",
           static_cast<long long>(NowMs() - last), g_taskStartMs.load() ? "yes" : "no");
      syscall(__NR_tgkill, getpid(), g_pluginTid.load(), SIGUSR2);
    }
  }
}
#endif

// ---- delayed tasks: one timer thread that forwards to the plugin queue -----------------
using Clock = std::chrono::steady_clock;
std::mutex g_timerMu;
std::condition_variable g_timerCv;
std::multimap<Clock::time_point, Task> g_timers;
bool g_timerThreadStarted = false;

void TimerThreadMain() {
  // Flash's frame timers (~30 fps) are driven from here: keep them on time under load.
  pthread_setname_np(pthread_self(), "FlashTimer");
  setpriority(PRIO_PROCESS, 0, -4);  // ANDROID_PRIORITY_DISPLAY
  std::unique_lock<std::mutex> lock(g_timerMu);
  for (;;) {
    if (g_timers.empty()) {
      g_timerCv.wait(lock);
      continue;
    }
    auto first = g_timers.begin();
    if (Clock::now() >= first->first) {
      Task t = std::move(first->second);
      g_timers.erase(first);
      lock.unlock();
      PostToPluginThread(std::move(t));
      lock.lock();
    } else {
      g_timerCv.wait_until(lock, first->first);
    }
  }
}

void DrainQueue() {
  JNIEnv* env = GetEnv();
  for (;;) {
    std::deque<Task> batch;
    {
      std::lock_guard<std::mutex> lock(g_mu);
      batch.swap(g_queue);
    }
    if (batch.empty()) return;
    for (auto& t : batch) {
      // We run inside Looper.pollOnce (a Java native frame that can live for a long
      // time), so give every task its own local-reference frame.
      if (env) env->PushLocalFrame(64);
      g_taskStartMs = NowMs();
      t();
      g_taskStartMs = 0;
      g_lastTaskEndMs = NowMs();
      if (env) {
        CheckAndClearException(env, "plugin task");
        env->PopLocalFrame(nullptr);
      }
    }
  }
}

int LooperCallback(int fd, int /*events*/, void* /*data*/) {
  uint64_t v;
  while (read(fd, &v, sizeof(v)) == sizeof(v)) {
  }
  DrainQueue();
  return 1;  // keep receiving callbacks
}

}  // namespace

void PluginThreadAttach(JNIEnv* /*env*/) {
  if (g_attached) return;
  ALooper* looper = ALooper_forThread();
  if (!looper) {
    LOGE("PluginThreadAttach: current thread has no Looper");
    return;
  }
  g_eventFd = eventfd(0, EFD_NONBLOCK | EFD_CLOEXEC);
  ALooper_addFd(looper, g_eventFd, ALOOPER_POLL_CALLBACK, ALOOPER_EVENT_INPUT, LooperCallback,
                nullptr);
  g_pluginThread = pthread_self();
  g_attached = true;
  {
    std::lock_guard<std::mutex> lock(g_timerMu);
    if (!g_timerThreadStarted) {
      g_timerThreadStarted = true;
      std::thread(TimerThreadMain).detach();
    }
  }
  g_pluginTid = gettid();
#ifndef NDEBUG
  std::thread(WatchdogMain).detach();
#endif
  LOGI("plugin thread attached (tid=%d)", gettid());
}

bool IsPluginThread() { return g_attached && pthread_equal(pthread_self(), g_pluginThread); }

void PostToPluginThread(Task task) {
  {
    std::lock_guard<std::mutex> lock(g_mu);
    g_queue.push_back(std::move(task));
  }
  if (g_eventFd >= 0) {
    uint64_t one = 1;
    (void)write(g_eventFd, &one, sizeof(one));
  }
}

void PostToPluginThreadDelayed(int delayMs, Task task) {
  if (delayMs <= 0) {
    PostToPluginThread(std::move(task));
    return;
  }
  std::lock_guard<std::mutex> lock(g_timerMu);
  g_timers.emplace(Clock::now() + std::chrono::milliseconds(delayMs), std::move(task));
  g_timerCv.notify_one();
}

bool RunOnPluginThreadSync(Task task, int timeoutMs) {
  if (IsPluginThread()) {
    task();
    return true;
  }
  struct State {
    std::mutex mu;
    std::condition_variable cv;
    bool done = false;
  };
  auto st = std::make_shared<State>();
  PostToPluginThread([st, task = std::move(task)]() {
    task();
    std::lock_guard<std::mutex> lock(st->mu);
    st->done = true;
    st->cv.notify_all();
  });
  std::unique_lock<std::mutex> lock(st->mu);
  return st->cv.wait_for(lock, std::chrono::milliseconds(timeoutMs), [&] { return st->done; });
}

}  // namespace fh
