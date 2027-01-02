// NPAPI host: plugin loading, NPN_* browser functions, instances, events and streams.
// Behaviour follows Firefox 55's Android plugin host (dom/plugins/base, esr52), which is the
// last browser Flash Player for Android was known to run in.
#include "host.h"

#include "elf_loader.h"
#include "symbol_resolver.h"

#include <fcntl.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <strings.h>
#include <unistd.h>

#include <algorithm>

namespace fh {

void InstallCrashHandler(const ElfImage* image);  // crash_handler.cpp
void ApplyFlashPatches(uintptr_t base, size_t size);  // flash_patches.cpp
void RaiseFlashHeapLimits(uintptr_t base);            // flash_patches.cpp
void LogFlashBacktrace(const char* what);              // crash_handler.cpp

namespace {

using NP_InitializeAndroidFunc = NPError (*)(NPNetscapeFuncs*, NPPluginFuncs*, JNIEnv*);
using NP_GetMIMEDescriptionFunc = const char* (*)();

ElfImage* g_image = nullptr;
NPPluginFuncs g_pf{};
NPNetscapeFuncs g_nf{};
bool g_loaded = false;
std::string g_dataDir;
std::string g_userAgent;

// Plugin-thread-only state.
std::map<int, Instance*> g_instances;
std::map<int64_t, Stream*> g_streams;  // owned by Instance::streams

std::atomic<int64_t> g_nextToken{1};
std::atomic<int64_t> g_pendingBytes{0};
std::atomic<uint32_t> g_nextTimerId{1};

// --------------------------------------------------------------------- helpers -------------
std::string OriginOf(const std::string& url) {
  size_t scheme = url.find("://");
  if (scheme == std::string::npos) return "null";
  size_t end = url.find_first_of("/?#", scheme + 3);
  return url.substr(0, end);
}

bool LooksLikeHeaderBlock(const std::string& block) {
  size_t pos = 0;
  while (pos < block.size()) {
    size_t nl = block.find('\n', pos);
    std::string line = block.substr(pos, nl == std::string::npos ? std::string::npos : nl - pos);
    if (!line.empty() && line.back() == '\r') line.pop_back();
    size_t colon = line.find(':');
    if (line.empty() || colon == std::string::npos || colon == 0) return false;
    for (size_t i = 0; i < colon; ++i) {
      char c = line[i];
      if (!(isalnum(static_cast<unsigned char>(c)) || c == '-' || c == '_')) return false;
    }
    if (nl == std::string::npos) break;
    pos = nl + 1;
  }
  return true;
}

// NPN_PostURL data may start with HTTP headers ("Content-type: ...\r\nContent-length: N\r\n\r\n"
// followed by the body). Flash always does this for URLLoader/NetConnection (AMF) POSTs.
void SplitPostData(const std::string& data, std::string* headers, std::vector<uint8_t>* body) {
  size_t bodyStart = 0;
  if (data.compare(0, 2, "\r\n") == 0) {
    bodyStart = 2;  // empty header section
  } else if (!data.empty() && data[0] == '\n') {
    bodyStart = 1;
  } else {
    size_t a = data.find("\r\n\r\n");
    size_t b = data.find("\n\n");
    size_t end = std::string::npos, sep = 0;
    if (a != std::string::npos && (b == std::string::npos || a <= b)) {
      end = a;
      sep = 4;
    } else if (b != std::string::npos) {
      end = b;
      sep = 2;
    }
    if (end != std::string::npos && LooksLikeHeaderBlock(data.substr(0, end))) {
      // Normalize to CRLF lines and drop Content-Length (recomputed by the HTTP stack).
      std::string block = data.substr(0, end);
      size_t pos = 0;
      while (pos <= block.size()) {
        size_t nl = block.find('\n', pos);
        std::string line =
            block.substr(pos, nl == std::string::npos ? std::string::npos : nl - pos);
        if (!line.empty() && line.back() == '\r') line.pop_back();
        if (!line.empty() && strncasecmp(line.c_str(), "content-length:", 15) != 0) {
          *headers += line;
          *headers += "\r\n";
        }
        if (nl == std::string::npos) break;
        pos = nl + 1;
      }
      bodyStart = end + sep;
    }
  }
  body->assign(data.begin() + static_cast<std::ptrdiff_t>(bodyStart), data.end());
}

bool ReadWholeFile(std::string path, std::string* out) {
  if (path.compare(0, 7, "file://") == 0) path = path.substr(7);
  int fd = open(path.c_str(), O_RDONLY | O_CLOEXEC);
  if (fd < 0) return false;
  char buf[65536];
  ssize_t n;
  while ((n = read(fd, buf, sizeof(buf))) > 0) out->append(buf, static_cast<size_t>(n));
  close(fd);
  return n == 0;
}

void NotifyAsync(int instanceId, std::string url, NPReason reason, void* notifyData) {
  PostToPluginThread([instanceId, url, reason, notifyData]() {
    Instance* inst = FindInstance(instanceId);
    if (inst && inst->running && g_pf.urlnotify)
      g_pf.urlnotify(&inst->npp, url.c_str(), reason, notifyData);
  });
}

// ----------------------------------------------------------------- streams ---------------
void SchedulePump(Stream* s, int delayMs);
void SendDrawSize(Instance* inst, bool quiet = false);
void EnableFlashDebugLog(ElfImage* img);
void LogFlashHeap(const char* where);

void CloseStream(Instance* inst, Stream* s, NPReason reason) {
  if (s->closed) return;
  s->closed = true;
  LogFlashHeap("stream done");
  LOGD("stream %lld done: reason=%d bytes=%d %s", static_cast<long long>(s->token), reason,
       s->offset, s->url.c_str());
  if (s->started && inst->running) {
    if (s->asFile) {
      fclose(s->asFile);
      s->asFile = nullptr;
      if (reason == NPRES_DONE && g_pf.asfile)
        g_pf.asfile(&inst->npp, &s->np, s->asFilePath.c_str());
    }
    if (g_pf.destroystream) g_pf.destroystream(&inst->npp, &s->np, reason);
  }
  if (s->notify && inst->running && g_pf.urlnotify)
    g_pf.urlnotify(&inst->npp, s->requestedUrl.c_str(), reason, s->notifyData);
  if (!s->notify && s->requestedUrl == inst->srcUrl && inst->running) SendDrawSize(inst);
  if (!s->asFilePath.empty()) unlink(s->asFilePath.c_str());
  for (auto& chunk : s->pending) g_pendingBytes -= static_cast<int64_t>(chunk.size());
  s->pending.clear();
  int64_t tok = s->token;
  g_streams.erase(tok);
  inst->streams.erase(tok);  // deletes s
}

void PumpStream(int64_t token) {
  auto it = g_streams.find(token);
  if (it == g_streams.end()) return;
  Stream* s = it->second;
  s->pumpScheduled = false;
  Instance* inst = FindInstance(s->instanceId);
  if (!inst || !inst->running || s->closed || !s->started) return;

  while (!s->pending.empty()) {
    std::vector<uint8_t>& chunk = s->pending.front();
    int32_t remaining = static_cast<int32_t>(chunk.size() - s->pendingFront);
    if (s->stype == NP_ASFILEONLY) {
      if (s->asFile) fwrite(chunk.data() + s->pendingFront, 1, static_cast<size_t>(remaining), s->asFile);
      s->offset += remaining;
    } else {
      int32_t ready = g_pf.writeready ? g_pf.writeready(&inst->npp, &s->np) : remaining;
      if (ready <= 0) {
        SchedulePump(s, 20);  // plugin is busy; try again shortly
        return;
      }
      int32_t len = std::min(ready, remaining);
      int32_t written = g_pf.write(&inst->npp, &s->np, s->offset,
                                   len, chunk.data() + s->pendingFront);
      if (written < 0) {
        java::CancelRequest(token);
        CloseStream(inst, s, NPRES_NETWORK_ERR);
        return;
      }
      if (s->asFile) fwrite(chunk.data() + s->pendingFront, 1, static_cast<size_t>(written), s->asFile);
      s->offset += written;
      s->pendingFront += static_cast<size_t>(written);
      if (s->pendingFront < chunk.size()) {
        SchedulePump(s, written == 0 ? 20 : 0);
        return;
      }
      g_pendingBytes -= static_cast<int64_t>(chunk.size());
      s->pending.pop_front();
      s->pendingFront = 0;
      continue;
    }
    g_pendingBytes -= static_cast<int64_t>(chunk.size());
    s->pending.pop_front();
    s->pendingFront = 0;
  }
  if (s->finished) CloseStream(inst, s, s->endReason);
}

void SchedulePump(Stream* s, int delayMs) {
  if (s->pumpScheduled) return;
  s->pumpScheduled = true;
  int64_t tok = s->token;
  PostToPluginThreadDelayed(delayMs, [tok]() { PumpStream(tok); });
}

NPError StartRequest(Instance* inst, const std::string& url, const char* target,
                     const std::string& method, const std::string& headers,
                     const std::vector<uint8_t>* body, bool notify, void* notifyData) {
  if (target && *target) {
    java::Navigate(inst->id, url, target);
    if (notify) NotifyAsync(inst->id, url, NPRES_DONE, notifyData);
    return NPERR_NO_ERROR;
  }
  if (strncasecmp(url.c_str(), "javascript:", 11) == 0) {
    std::string expr = "__fb.evalEnc(";
    AppendJsString(expr, url.c_str() + 11, url.size() - 11);
    expr += ")";
    NPVariant r;
    VOID_TO_NPVARIANT(r);
    RunJs(inst, expr, &r);
    g_nf.releasevariantvalue(&r);
    if (notify) NotifyAsync(inst->id, url, NPRES_DONE, notifyData);
    return NPERR_NO_ERROR;
  }
  auto s = std::make_unique<Stream>();
  s->token = g_nextToken++;
  s->instanceId = inst->id;
  s->requestedUrl = url;
  s->url = url;
  s->notify = notify;
  s->notifyData = notifyData;
  int64_t tok = s->token;
  g_streams[tok] = s.get();
  inst->streams[tok] = std::move(s);
  LOGD("stream %lld: %s %s%s", static_cast<long long>(tok), method.c_str(), url.c_str(),
       notify ? " (notify)" : "");
  java::StartRequest(inst->id, tok, url, method, headers, body);
  return NPERR_NO_ERROR;
}

// Wrap a call that must run on the plugin thread. NPAPI requires plugins to call NPN
// functions on the plugin thread, but be tolerant: hop over asynchronously if not.
template <typename F>
NPError OnPluginThread(NPP npp, F fn) {
  Instance* inst = FromNPP(npp);
  if (!inst) return NPERR_INVALID_INSTANCE_ERROR;
  if (IsPluginThread()) return fn(inst);
  LOGW("NPN URL call from a non-plugin thread; dispatching asynchronously");
  int id = inst->id;
  PostToPluginThread([id, fn]() {
    if (Instance* i = FindInstance(id)) fn(i);
  });
  return NPERR_NO_ERROR;
}

// ------------------------------------------------------------- NPN_* functions -----------
NPError npn_geturlnotify(NPP npp, const char* url, const char* target, void* notifyData) {
  if (!url) return NPERR_INVALID_URL;
  std::string u(url), t(target ? target : "");
  bool hasTarget = target != nullptr;
  return OnPluginThread(npp, [u, t, hasTarget, notifyData](Instance* inst) {
    return StartRequest(inst, u, hasTarget ? t.c_str() : nullptr, "GET", "", nullptr, true,
                        notifyData);
  });
}

NPError npn_geturl(NPP npp, const char* url, const char* target) {
  if (!url) return NPERR_INVALID_URL;
  std::string u(url), t(target ? target : "");
  bool hasTarget = target != nullptr;
  return OnPluginThread(npp, [u, t, hasTarget](Instance* inst) {
    return StartRequest(inst, u, hasTarget ? t.c_str() : nullptr, "GET", "", nullptr, false,
                        nullptr);
  });
}

NPError PostCommon(NPP npp, const char* url, const char* target, uint32_t len, const char* buf,
                   NPBool file, bool notify, void* notifyData) {
  if (!url) return NPERR_INVALID_URL;
  std::string raw;
  if (file) {
    if (!ReadWholeFile(std::string(buf, len), &raw)) return NPERR_FILE_NOT_FOUND;
  } else if (buf && len) {
    raw.assign(buf, len);
  }
  std::string headers;
  std::vector<uint8_t> body;
  SplitPostData(raw, &headers, &body);
  std::string u(url), t(target ? target : "");
  bool hasTarget = target != nullptr;
  return OnPluginThread(npp, [=](Instance* inst) {
    return StartRequest(inst, u, hasTarget ? t.c_str() : nullptr, "POST", headers, &body, notify,
                        notifyData);
  });
}

NPError npn_posturlnotify(NPP npp, const char* url, const char* target, uint32_t len,
                          const char* buf, NPBool file, void* notifyData) {
  return PostCommon(npp, url, target, len, buf, file, true, notifyData);
}

NPError npn_posturl(NPP npp, const char* url, const char* target, uint32_t len, const char* buf,
                    NPBool file) {
  return PostCommon(npp, url, target, len, buf, file, false, nullptr);
}

NPError npn_requestread(NPStream*, NPByteRange*) { return NPERR_STREAM_NOT_SEEKABLE; }
NPError npn_newstream(NPP, NPMIMEType, const char*, NPStream**) { return NPERR_GENERIC_ERROR; }
int32_t npn_write(NPP, NPStream*, int32_t, void*) { return -1; }

NPError npn_destroystream(NPP npp, NPStream* stream, NPReason reason) {
  Instance* inst = FromNPP(npp);
  if (!inst || !stream) return NPERR_INVALID_PARAM;
  for (auto& kv : inst->streams) {
    if (&kv.second->np == stream) {
      int64_t tok = kv.first;
      int id = inst->id;
      java::CancelRequest(tok);
      // Never tear the stream down re-entrantly inside NPP_Write.
      PostToPluginThread([id, tok, reason]() {
        Instance* i = FindInstance(id);
        auto it = g_streams.find(tok);
        if (i && it != g_streams.end()) CloseStream(i, it->second, reason);
      });
      return NPERR_NO_ERROR;
    }
  }
  return NPERR_INVALID_PARAM;
}

void npn_status(NPP, const char* message) {
  if (message && *message) java::PluginStatus(message);
}
const char* npn_useragent(NPP) { return g_userAgent.c_str(); }
void* npn_memalloc(uint32_t size) { return malloc(size); }
void npn_memfree(void* ptr) { free(ptr); }
uint32_t npn_memflush(uint32_t) { return 0; }
void npn_reloadplugins(NPBool) {}
void* npn_getJavaEnv() { return nullptr; }
void* npn_getJavaPeer(NPP) { return nullptr; }

NPError npn_getvalue(NPP npp, NPNVariable variable, void* result) {
  if (!result) return NPERR_INVALID_PARAM;
  bool handled = false;
  NPError e = AnpGetValue(npp, static_cast<int>(variable), result, &handled);
  if (handled) return e;

  Instance* inst = FromNPP(npp);
  switch (static_cast<int>(variable)) {
    case NPNVjavascriptEnabledBool:
      *static_cast<NPBool*>(result) = true;
      return NPERR_NO_ERROR;
    case NPNVasdEnabledBool:
    case NPNVisOfflineBool:
    case NPNVSupportsXEmbedBool:
    case NPNVprivateModeBool:
      *static_cast<NPBool*>(result) = false;
      return NPERR_NO_ERROR;
    case NPNVSupportsWindowless:
      *static_cast<NPBool*>(result) = true;
      return NPERR_NO_ERROR;
    case NPNVWindowNPObject:
      if (!inst) return NPERR_INVALID_INSTANCE_ERROR;
      if (!inst->windowObject) inst->windowObject = NewJsObject(inst, 0);
      g_nf.retainobject(reinterpret_cast<NPObject*>(inst->windowObject));
      *static_cast<NPObject**>(result) = reinterpret_cast<NPObject*>(inst->windowObject);
      return NPERR_NO_ERROR;
    case NPNVPluginElementNPObject:
      if (!inst || inst->elementJsId < 0) return NPERR_GENERIC_ERROR;
      if (!inst->elementObject) inst->elementObject = NewJsObject(inst, inst->elementJsId);
      g_nf.retainobject(reinterpret_cast<NPObject*>(inst->elementObject));
      *static_cast<NPObject**>(result) = reinterpret_cast<NPObject*>(inst->elementObject);
      return NPERR_NO_ERROR;
    case NPNVdocumentOrigin: {
      if (!inst) return NPERR_INVALID_INSTANCE_ERROR;
      std::string o = OriginOf(inst->pageUrl);
      char* s = static_cast<char*>(npn_memalloc(static_cast<uint32_t>(o.size() + 1)));
      memcpy(s, o.c_str(), o.size() + 1);
      *static_cast<char**>(result) = s;
      return NPERR_NO_ERROR;
    }
    case NPNVCSSZoomFactor:
      *static_cast<double*>(result) = 1.0;
      return NPERR_NO_ERROR;
    case NPNVDOMElement:
    case NPNVDOMWindow:
    case NPNVserviceManager:
      *static_cast<void**>(result) = nullptr;
      return NPERR_GENERIC_ERROR;
    default:
      LOGD("NPN_GetValue: unhandled variable %d", static_cast<int>(variable));
      return NPERR_GENERIC_ERROR;
  }
}

NPError npn_setvalue(NPP npp, NPPVariable variable, void* value) {
  Instance* inst = FromNPP(npp);
  switch (static_cast<int>(variable)) {
    case kRequestDrawingModel_ANPSetValue:
      if (inst) inst->drawingModel = static_cast<int32_t>(reinterpret_cast<intptr_t>(value));
      LOGI("plugin requested drawing model %d", inst ? inst->drawingModel : -1);
      return NPERR_NO_ERROR;
    case kAcceptEvents_ANPSetValue: {
      // Header says the flags are passed by value; old WebKit dereferenced a pointer.
      uintptr_t v = reinterpret_cast<uintptr_t>(value);
      uint32_t flags = v < 0x1000 ? static_cast<uint32_t>(v) : *reinterpret_cast<uint32_t*>(v);
      if (inst) inst->acceptEvents = flags;
      LOGI("plugin accepts events 0x%x", flags);
      return NPERR_NO_ERROR;
    }
    case NPPVpluginWindowBool:
    case NPPVpluginTransparentBool:
    case NPPVpluginKeepLibraryInMemory:
    case NPPVpluginUsesDOMForCursorBool:
      return NPERR_NO_ERROR;
    default:
      LOGD("NPN_SetValue: unhandled variable %d", static_cast<int>(variable));
      return NPERR_GENERIC_ERROR;
  }
}

// Flash paints into the ANativeWindow from inside its kDraw handler, so an invalidation is
// answered with a (coalesced) kDraw event, like Android WebKit did.
void ScheduleDraw(NPP npp) {
  Instance* inst = FromNPP(npp);
  if (!inst || inst->drawPending) return;
  inst->drawPending = true;
  static std::atomic<int> n{0};
  if (++n <= 3 || n % 300 == 0) LOGI("NPN_InvalidateRect #%d", n.load());
  int id = inst->id;
  PostToPluginThread([id]() {
    Instance* i = FindInstance(id);
    if (!i) return;
    i->drawPending = false;
    SendDrawSize(i, true);
  });
}
void npn_invalidaterect(NPP npp, NPRect*) { ScheduleDraw(npp); }
void npn_invalidateregion(NPP npp, NPRegion) { ScheduleDraw(npp); }
void npn_forceredraw(NPP npp) { ScheduleDraw(npp); }
void npn_pushpopupsenabledstate(NPP, NPBool) {}
void npn_poppopupsenabledstate(NPP) {}

void npn_pluginthreadasynccall(NPP npp, void (*func)(void*), void* userData) {
  static std::atomic<int> calls{0};
  int c = ++calls;
  if (c == 1 || c % 500 == 0) LOGI("NPN_PluginThreadAsyncCall: %d calls", c);
#ifndef NDEBUG
  if (!IsPluginThread() && g_image) {
    LOGD("AsyncCall from tid %d: func=+0x%lx", gettid(),
         static_cast<unsigned long>(reinterpret_cast<uintptr_t>(func) - ElfBase(g_image)));
  }
#endif
  Instance* inst = FromNPP(npp);
  int id = inst ? inst->id : 0;
  PostToPluginThread([id, func, userData]() {
    if (id == 0 || FindInstance(id)) func(userData);
  });
}

NPError npn_getvalueforurl(NPP, NPNURLVariable variable, const char* url, char** value,
                           uint32_t* len) {
  if (!url || !value || !len) return NPERR_INVALID_PARAM;
  std::string v;
  if (variable == NPNURLVCookie) v = java::GetCookie(url);
  else if (variable == NPNURLVProxy) v = "DIRECT";
  else return NPERR_INVALID_PARAM;
  *value = static_cast<char*>(npn_memalloc(static_cast<uint32_t>(v.size() + 1)));
  memcpy(*value, v.c_str(), v.size() + 1);
  *len = static_cast<uint32_t>(v.size());
  return NPERR_NO_ERROR;
}

NPError npn_setvalueforurl(NPP, NPNURLVariable variable, const char* url, const char* value,
                           uint32_t len) {
  if (variable != NPNURLVCookie || !url || !value) return NPERR_INVALID_PARAM;
  java::SetCookie(url, std::string(value, len));
  return NPERR_NO_ERROR;
}

NPError npn_getauthenticationinfo(NPP, const char*, const char*, int32_t, const char*,
                                  const char*, char**, uint32_t*, char**, uint32_t*) {
  return NPERR_GENERIC_ERROR;
}

struct TimerInfo {
  int instanceId;
  uint32_t id;
  uint32_t interval;
  bool repeat;
  void (*func)(NPP, uint32_t);
  int64_t dueMs;  // monotonic time this tick was due
};

int64_t MonotonicMs() {
  timespec ts;
  clock_gettime(CLOCK_MONOTONIC, &ts);
  return ts.tv_sec * 1000LL + ts.tv_nsec / 1000000;
}

void FireTimer(TimerInfo t) {
  static std::atomic<int> fired{0};
  Instance* inst = FindInstance(t.instanceId);
  if (!inst || !inst->running || !inst->timers.count(t.id)) {
    LOGD("timer #%u dropped (instance %s, scheduled=%d)", t.id, inst ? "alive" : "gone",
         inst ? static_cast<int>(inst->timers.count(t.id)) : -1);
    return;
  }
  int f = ++fired;
  if (f <= 5 || f % 300 == 0) {
    LOGI("timers fired: %d (last #%u)", f, t.id);
    LogFlashHeap("timers");
  }
  if (!t.repeat) inst->timers.erase(t.id);
  t.func(&inst->npp, t.id);
  inst = FindInstance(t.instanceId);  // the callback may have destroyed things
  if (t.repeat && inst && inst->timers.count(t.id)) {
    // Fixed rate: the next tick is due one interval after this one was due, not after the
    // callback finished; otherwise every frame Flash renders is followed by a full idle
    // interval (on a slow phone ~75 ms of work + 33 ms idle). When Flash runs late, fire
    // right away but skip the missed ticks so they never pile up in the queue.
    TimerInfo next = t;
    int64_t now = MonotonicMs();
    next.dueMs = t.dueMs + t.interval;
    if (next.dueMs < now) next.dueMs = now;
    PostToPluginThreadDelayed(static_cast<int>(next.dueMs - now), [next]() { FireTimer(next); });
  }
}

uint32_t npn_scheduletimer(NPP npp, uint32_t interval, NPBool repeat,
                           void (*timerFunc)(NPP, uint32_t)) {
  Instance* inst = FromNPP(npp);
  if (!inst || !timerFunc) return 0;
  TimerInfo t{inst->id, g_nextTimerId++, interval, repeat != 0, timerFunc,
              MonotonicMs() + interval};
  LOGI("NPN_ScheduleTimer #%u every %u ms repeat=%d", t.id, interval, repeat);
  auto add = [t]() {
    if (Instance* i = FindInstance(t.instanceId)) i->timers.insert(t.id);
    PostToPluginThreadDelayed(static_cast<int>(t.interval), [t]() { FireTimer(t); });
  };
  if (IsPluginThread()) add();
  else PostToPluginThread(add);
  return t.id;
}

void npn_unscheduletimer(NPP npp, uint32_t timerID) {
  Instance* inst = FromNPP(npp);
  LOGI("NPN_UnscheduleTimer #%u", timerID);
  LogFlashBacktrace("NPN_UnscheduleTimer");
  if (!inst) return;
  int id = inst->id;
  auto rm = [id, timerID]() {
    if (Instance* i = FindInstance(id)) i->timers.erase(timerID);
  };
  if (IsPluginThread()) rm();
  else PostToPluginThread(rm);
}

NPError npn_popupcontextmenu(NPP, NPMenu*) { return NPERR_GENERIC_ERROR; }
NPBool npn_convertpoint(NPP, double, double, NPCoordinateSpace, double*, double*,
                        NPCoordinateSpace) {
  return false;
}
NPBool npn_handleevent(NPP, void*, NPBool) { return false; }
NPBool npn_unfocusinstance(NPP, NPFocusDirection) { return false; }
void npn_urlredirectresponse(NPP, void*, NPBool) {}
NPError npn_initasyncsurface(NPP, NPSize*, NPImageFormat, void*, NPAsyncSurface*) {
  return NPERR_GENERIC_ERROR;
}
NPError npn_finalizeasyncsurface(NPP, NPAsyncSurface*) { return NPERR_GENERIC_ERROR; }
void npn_setcurrentasyncsurface(NPP, NPAsyncSurface*, NPRect*) {}

void FillNetscapeFuncs(NPNetscapeFuncs* f) {
  memset(f, 0, sizeof(*f));
  f->size = sizeof(*f);
  f->version = (NP_VERSION_MAJOR << 8) | NP_VERSION_MINOR;
  f->geturl = npn_geturl;
  f->posturl = npn_posturl;
  f->requestread = npn_requestread;
  f->newstream = npn_newstream;
  f->write = npn_write;
  f->destroystream = npn_destroystream;
  f->status = npn_status;
  f->uagent = npn_useragent;
  f->memalloc = npn_memalloc;
  f->memfree = npn_memfree;
  f->memflush = npn_memflush;
  f->reloadplugins = npn_reloadplugins;
  f->getJavaEnv = npn_getJavaEnv;
  f->getJavaPeer = npn_getJavaPeer;
  f->geturlnotify = npn_geturlnotify;
  f->posturlnotify = npn_posturlnotify;
  f->getvalue = npn_getvalue;
  f->setvalue = npn_setvalue;
  f->invalidaterect = npn_invalidaterect;
  f->invalidateregion = npn_invalidateregion;
  f->forceredraw = npn_forceredraw;
  f->pushpopupsenabledstate = npn_pushpopupsenabledstate;
  f->poppopupsenabledstate = npn_poppopupsenabledstate;
  f->pluginthreadasynccall = npn_pluginthreadasynccall;
  f->getvalueforurl = npn_getvalueforurl;
  f->setvalueforurl = npn_setvalueforurl;
  f->getauthenticationinfo = npn_getauthenticationinfo;
  f->scheduletimer = npn_scheduletimer;
  f->unscheduletimer = npn_unscheduletimer;
  f->popupcontextmenu = npn_popupcontextmenu;
  f->convertpoint = npn_convertpoint;
  f->handleevent = npn_handleevent;
  f->unfocusinstance = npn_unfocusinstance;
  f->urlredirectresponse = npn_urlredirectresponse;
  f->initasyncsurface = npn_initasyncsurface;
  f->finalizeasyncsurface = npn_finalizeasyncsurface;
  f->setcurrentasyncsurface = npn_setcurrentasyncsurface;
  InitRuntimeFuncs(f);  // identifiers, NPObject, invoke/evaluate/...
}

// Debug aid for Flash 16.1.115 (armeabi-v7a) only: its internal trace function at +0x223370
// prints when bit <level> of a mask at +0x777f74 is set. Verified by instruction bytes.
void EnableFlashDebugLog(ElfImage* img) {
  const char* trace = getenv("FLASHHOST_TRACE");
  if (!trace || strcmp(trace, "0") == 0) return;
  auto* code = reinterpret_cast<const uint16_t*>(ElfBase(img) + 0x223370);
  if (code[0] != 0xb40e || code[1] != 0x4949 || code[4] != 0x6809) {
    LOGI("Flash trace patch: unknown build, skipped");
    return;
  }
  *reinterpret_cast<uint32_t*>(ElfBase(img) + 0x777f74) = 0xffffffffu;
  LOGI("Flash internal trace enabled");
}

// Debug aid for Flash 16.1.115 (armeabi-v7a) only: MMgc GCHeap state. The GCHeap instance
// pointer lives at +0x77ac7c (verified via the mm.cfg HeapSoftLimit parser at +0x225b8c).
// Fields: +0x8dc hard limit, +0x8e0 soft limit (4 KB blocks), +0x9c0 memory status
// (0 normal, 1 soft limit, 2 hard limit, 3 abort).
void LogFlashHeap(const char* where) {
#ifndef NDEBUG
  if (!g_image) return;
  uintptr_t base = ElfBase(g_image);
  auto* code = reinterpret_cast<const uint16_t*>(base + 0x225b8c);
  if (code[0] != 0xf8d1 || code[1] != 0x38e0) return;
  auto* heap = *reinterpret_cast<uint8_t**>(base + 0x77ac7c);
  if (!heap) return;
  auto f = [heap](uint32_t off) { return *reinterpret_cast<uint32_t*>(heap + off); };
  uint32_t used = f(0x9d8) + f(0x5e4) + (f(0x8cc) >> 12) - f(0x5e8);
  LOGI("GCHeap[%s]: used=%u MB soft=%u MB hard=%u MB status=%u", where, used / 256,
       f(0x8e0) / 256, f(0x8dc) / 256, f(0x9c0));
#else
  (void)where;
#endif
}

void SendDrawSize(Instance* inst, bool quiet) {
  if (inst->drawingModel != kOpenGL_ANPDrawingModel) return;
  ANPEvent ev{};
  ev.inSize = sizeof(ANPEvent);
  ev.eventType = kDraw_ANPEventType;
  ev.data.draw.model = kOpenGL_ANPDrawingModel;
  ev.data.draw.data.surfaceSize.width = inst->width;
  ev.data.draw.data.surfaceSize.height = inst->height;
  int16_t handled = HostSendEvent(inst, &ev);
  if (!quiet) LOGI("kDraw(OpenGL %dx%d) -> %d", inst->width, inst->height, handled);
}

void CallSetWindow(Instance* inst) {
  NPWindow& w = inst->npWindow;
  w.window = nullptr;  // drawing goes through ANPNativeWindowInterface, not NPWindow
  w.x = 0;
  w.y = 0;
  w.width = static_cast<uint32_t>(inst->width);
  w.height = static_cast<uint32_t>(inst->height);
  w.clipRect.top = 0;
  w.clipRect.left = 0;
  w.clipRect.bottom = static_cast<uint16_t>(inst->height);
  w.clipRect.right = static_cast<uint16_t>(inst->width);
  w.type = NPWindowTypeDrawable;
  if (g_pf.setwindow) g_pf.setwindow(&inst->npp, &w);
}

}  // namespace

// =================================================================== public API ===========
bool HostLoadPlugin(JNIEnv* env, const std::string& libPath, const std::string& dataDir,
                    const std::string& userAgent, std::string* error) {
  if (g_loaded) return true;
  g_dataDir = dataDir;
  g_userAgent = userAgent;
  setenv("ANDROID_PLUGIN_DATADIR", dataDir.c_str(), 1);
  setenv("HOME", dataDir.c_str(), 1);  // Flash looks for $HOME/mm.cfg and ~/.macromedia
#ifndef NDEBUG
  setenv("FLASHHOST_TRACE", "1", 0);
#endif

  ElfLoadStats stats;
  g_image = ElfLoad(libPath.c_str(), ResolveFlashImport, error, &stats, ApplyFlashPatches);
  if (!g_image) return false;
  SetFlashImage(g_image);
  InstallCrashHandler(g_image);
  ElfRunInitializers(g_image);
  EnableFlashDebugLog(g_image);

  auto npInit = reinterpret_cast<NP_InitializeAndroidFunc>(ElfFindSymbol(g_image, "NP_Initialize"));
  auto getMime =
      reinterpret_cast<NP_GetMIMEDescriptionFunc>(ElfFindSymbol(g_image, "NP_GetMIMEDescription"));
  if (!npInit) {
    *error = "NP_Initialize not found";
    return false;
  }
  if (getMime) LOGI("plugin MIME description: %s", getMime());

  FillNetscapeFuncs(&g_nf);
  memset(&g_pf, 0, sizeof(g_pf));
  g_pf.size = sizeof(g_pf);
  g_pf.version = (NP_VERSION_MAJOR << 8) | NP_VERSION_MINOR;
  NPError err = npInit(&g_nf, &g_pf, env);
  if (err != NPERR_NO_ERROR) {
    *error = "NP_Initialize failed: " + std::to_string(err);
    return false;
  }
  if (!g_pf.newp || !g_pf.write || !g_pf.event) {
    *error = "plugin did not provide required NPP functions";
    return false;
  }
  g_loaded = true;
  RaiseFlashHeapLimits(ElfBase(g_image));
  LOGI("Flash plugin initialized (plugin funcs version %d, size %d)", g_pf.version, g_pf.size);
  return true;
}

bool HostIsLoaded() { return g_loaded; }
const NPPluginFuncs& PluginFuncs() { return g_pf; }
const std::string& HostDataDir() { return g_dataDir; }

Instance* FindInstance(int id) {
  auto it = g_instances.find(id);
  return it == g_instances.end() ? nullptr : it->second;
}

Instance* FromNPP(NPP npp) { return npp ? static_cast<Instance*>(npp->ndata) : nullptr; }

int16_t HostSendEvent(Instance* inst, ANPEvent* event) {
  if (!inst || !inst->running || !g_pf.event) return 0;
  return g_pf.event(&inst->npp, event);
}

void HostCreateInstance(int id, std::vector<std::string> names, std::vector<std::string> values,
                        std::string srcUrl, std::string pageUrl, int elementJsId,
                        ANativeWindow* window, int w, int h) {
  if (!g_loaded) {
    LOGE("create instance %d: plugin not loaded", id);
    if (window) ANativeWindow_release(window);
    return;
  }
  auto* inst = new Instance();
  inst->id = id;
  inst->npp.ndata = inst;
  inst->srcUrl = std::move(srcUrl);
  inst->pageUrl = std::move(pageUrl);
  inst->elementJsId = elementJsId;
  inst->window = window;
  inst->width = w;
  inst->height = h;
  inst->argn = std::move(names);
  inst->argv = std::move(values);
  // Flash for Android starts instances in "Click2Play" mode (play-icon overlay, paused until
  // tapped) unless they have hasPriority. Its tap-to-start path then crashes on a stale
  // thread-local player pointer (Firefox 55 crashes the same way). Always start immediately.
  bool hasPriority = false;
  for (auto& n : inst->argn)
    if (strcasecmp(n.c_str(), "haspriority") == 0) hasPriority = true;
  if (!hasPriority) {
    size_t sep = inst->argn.size();
    for (size_t i = 0; i < inst->argn.size(); ++i)
      if (inst->argn[i] == "PARAM") sep = i;
    inst->argn.insert(inst->argn.begin() + static_cast<std::ptrdiff_t>(sep), "hasPriority");
    inst->argv.insert(inst->argv.begin() + static_cast<std::ptrdiff_t>(sep), "true");
  }
#ifndef NDEBUG
  // Debug aid: FLASHHOST_QUALITY=low|medium|high overrides the embed's quality attribute.
  if (const char* q = getenv("FLASHHOST_QUALITY")) {
    for (size_t i = 0; i < inst->argn.size() && inst->argn[i] != "PARAM"; ++i)
      if (strcasecmp(inst->argn[i].c_str(), "quality") == 0) inst->argv[i] = q;
    LOGI("quality forced to %s", q);
  }
#endif
  g_instances[id] = inst;

  std::vector<char*> argn, argv;
  for (size_t i = 0; i < inst->argn.size(); ++i) {
    argn.push_back(const_cast<char*>(inst->argn[i].c_str()));
    argv.push_back(const_cast<char*>(inst->argv[i].c_str()));
  }
  LOGI("NPP_New #%d src=%s (%zu args) %dx%d", id, inst->srcUrl.c_str(), argn.size(), w, h);
  NPError err = g_pf.newp(const_cast<char*>(inst->mime.c_str()), &inst->npp, NP_EMBED,
                          static_cast<int16_t>(argn.size()), argn.data(), argv.data(), nullptr);
  if (err != NPERR_NO_ERROR) {
    LOGE("NPP_New failed: %d", err);
    g_instances.erase(id);
    if (inst->window) ANativeWindow_release(inst->window);
    delete inst;
    return;
  }
  inst->running = true;
  RaiseFlashHeapLimits(ElfBase(g_image));
  CallSetWindow(inst);
  SendDrawSize(inst);
  // Like Firefox: no lifecycle events at creation. Flash starts "on screen + foreground";
  // unpaired pause/offscreen events leave it stuck in its paused state (play-icon overlay).

  if (!inst->srcUrl.empty())
    StartRequest(inst, inst->srcUrl, nullptr, "GET", "", nullptr, false, nullptr);
}

void HostSetWindow(int id, ANativeWindow* window, int w, int h) {
  Instance* inst = FindInstance(id);
  if (!inst) {
    if (window) ANativeWindow_release(window);
    return;
  }
  if (window && window != inst->window) {
    // Flash holds on to the window it acquired; we keep the SurfaceTexture alive on the Java
    // side so this should only happen if the view was recreated from scratch.
    LOGW("instance %d: native window replaced", id);
    if (inst->window) ANativeWindow_release(inst->window);
    inst->window = window;
  } else if (window) {
    ANativeWindow_release(window);  // same window, drop the extra reference
  }
  if (w != inst->width || h != inst->height) {
    inst->width = w;
    inst->height = h;
    CallSetWindow(inst);
    SendDrawSize(inst);
  }
}

void HostDestroyInstance(int id) {
  Instance* inst = FindInstance(id);
  if (!inst) return;
  LOGI("NPP_Destroy #%d", id);
  for (auto& kv : inst->streams) java::CancelRequest(kv.first);
  if (inst->fullScreen) java::ExitFullScreen(id);
  inst->timers.clear();
  if (inst->running && g_pf.destroy) {
    NPSavedData* saved = nullptr;
    g_pf.destroy(&inst->npp, &saved);
    if (saved) {
      free(saved->buf);
      free(saved);
    }
  }
  inst->running = false;
  for (auto& kv : inst->streams) {
    for (auto& chunk : kv.second->pending) g_pendingBytes -= static_cast<int64_t>(chunk.size());
    if (kv.second->asFile) fclose(kv.second->asFile);
    g_streams.erase(kv.first);
  }
  inst->streams.clear();
  ReleaseInstanceObjects(inst);
  if (inst->fullScreenView) {
    GetEnv()->DeleteGlobalRef(inst->fullScreenView);
    inst->fullScreenView = nullptr;
  }
  if (inst->window) ANativeWindow_release(inst->window);
  g_instances.erase(id);
  delete inst;
}

void HostSendLifecycle(int id, ANPLifecycleAction action) {
  Instance* inst = FindInstance(id);
  if (!inst) return;
  static const char* const kNames[] = {"pause", "resume", "gainFocus", "loseFocus", "freeMemory",
                                       "onLoad", "enterFullScreen", "exitFullScreen", "onScreen",
                                       "offScreen"};
  LOGI("lifecycle #%d %s", id, action < 10 ? kNames[action] : "?");
  ANPEvent ev{};
  ev.inSize = sizeof(ANPEvent);
  ev.eventType = kLifecycle_ANPEventType;
  ev.data.lifecycle.action = action;
  HostSendEvent(inst, &ev);
}

static int16_t SendMouse(Instance* inst, ANPMouseAction action, int x, int y) {
  ANPEvent ev{};
  ev.inSize = sizeof(ANPEvent);
  ev.eventType = kMouse_ANPEventType;
  ev.data.mouse.action = action;
  ev.data.mouse.x = x;
  ev.data.mouse.y = y;
  return HostSendEvent(inst, &ev);
}

static std::atomic<int> g_lastTapId{-1};
static std::atomic<int64_t> g_lastTapMs{0};

void NoteFlashTap(int id) {
  timespec ts;
  clock_gettime(CLOCK_MONOTONIC, &ts);
  g_lastTapMs = ts.tv_sec * 1000LL + ts.tv_nsec / 1000000;
  g_lastTapId = id;
}

// Flash redraws a focused editable TextField (caret / selected text) right after a click while it
// has focus; a click elsewhere makes Flash call showKeyboard(false), which hides it again.
void NoteTextFieldFocused() {
  int id = TakeRecentTap();  // the tap that focused it (or opened its dialog)
  if (id >= 0) {
    LOGI("text field focused after tap -> keyboard for #%d", id);
    java::ShowKeyboard(id, true);
  }
}

void NoteTextFieldBlurred() {}

int TakeRecentTap() {
  int id = g_lastTapId.load();
  if (id < 0) return -1;
  timespec ts;
  clock_gettime(CLOCK_MONOTONIC, &ts);
  int64_t now = ts.tv_sec * 1000LL + ts.tv_nsec / 1000000;
  if (now - g_lastTapMs.load() > 1500) return -1;
  return g_lastTapId.exchange(-1);
}

static int16_t SendTouch(Instance* inst, int action, int x, int y) {
  ANPEvent ev{};
  ev.inSize = sizeof(ANPEvent);
  ev.eventType = kTouch_ANPEventType;
  ev.data.touch.action = action;
  ev.data.touch.modifiers = 0;
  ev.data.touch.x = x;
  ev.data.touch.y = y;
  return HostSendEvent(inst, &ev);
}

// Desktop mode ("tap = click, drag = drag"). Flash 16's own touch handling breaks desktop games:
// it declines the touch-up of a finger tap held for more than a frame, and after a touch gesture
// its mouse position is left somewhere off-stage, so a "follow the mouse" tool (Empires & Allies
// Move) sends the camera into the void (purple screen). So nothing is sent on finger-down:
//  - lifted without moving past the slop: a pure mouse click (down+up together), exactly like
//    mouse mode / a desktop click;
//  - moved past the slop: the held touch-down is sent, then moves and the up as touch events,
//    so map panning and other drags still work.
void HostTouch(int id, int action, int x, int y, int mode) {
  Instance* inst = FindInstance(id);
  if (!inst) return;
  if (mode == kTouchModeMouse || !(inst->acceptEvents & kTouch_ANPEventFlag)) {
    if (action == kDown_ANPTouchAction) SendMouse(inst, kDown_ANPMouseAction, x, y);
    else if (action == kUp_ANPTouchAction) {
      SendMouse(inst, kUp_ANPMouseAction, x, y);
      NoteFlashTap(id);
    }
    return;
  }
  if (mode == kTouchModeTouch) {  // raw Flash mobile touch handling
    SendTouch(inst, action, x, y);
    return;
  }
  constexpr int kTapSlop = 12;  // Flash content pixels
  switch (action) {
    case kDown_ANPTouchAction:
      inst->touchDownX = x;
      inst->touchDownY = y;
      inst->touchMoved = false;  // here: "touch gesture started (down sent to Flash)"
      return;
    case kMove_ANPTouchAction:
      if (!inst->touchMoved) {
        if (abs(x - inst->touchDownX) <= kTapSlop && abs(y - inst->touchDownY) <= kTapSlop) return;
        inst->touchMoved = true;
        SendTouch(inst, kDown_ANPTouchAction, inst->touchDownX, inst->touchDownY);
      }
      SendTouch(inst, action, x, y);
      return;
    case kUp_ANPTouchAction:
      if (inst->touchMoved) {
        SendTouch(inst, action, x, y);
      } else {
        int16_t h1 = SendMouse(inst, kDown_ANPMouseAction, inst->touchDownX, inst->touchDownY);
        int16_t h2 = SendMouse(inst, kUp_ANPMouseAction, inst->touchDownX, inst->touchDownY);
        LOGD("touch #%d: tap -> mouse click %d,%d handled=%d/%d", id, inst->touchDownX,
             inst->touchDownY, h1, h2);
        NoteFlashTap(id);
      }
      inst->touchMoved = false;
      return;
    default:  // cancel
      if (inst->touchMoved) SendTouch(inst, action, x, y);
      inst->touchMoved = false;
      return;
  }
}

void HostKey(int id, int action, int keyCode, int unichar, int modifiers, int repeat) {
  Instance* inst = FindInstance(id);
  if (!inst) return;
  ANPEvent ev{};
  ev.inSize = sizeof(ANPEvent);
  ev.eventType = kKey_ANPEventType;
  ev.data.key.action = action;
  ev.data.key.nativeCode = keyCode;
  ev.data.key.virtualCode = 0;
  ev.data.key.modifiers = static_cast<ANPKeyModifier>(modifiers);
  ev.data.key.repeatCount = repeat;
  ev.data.key.unichar = unichar;
  int16_t handled = HostSendEvent(inst, &ev);
  LOGD("key #%d act=%d code=%d char=%d handled=%d", id, action, keyCode, unichar, handled);
}

void HostExitFullScreen(int id) {
  Instance* inst = FindInstance(id);
  if (!inst || !inst->fullScreen) return;
  java::ExitFullScreen(id);
  inst->fullScreen = false;
  HostSendLifecycle(id, kExitFullScreen_ANPLifecycleAction);
}

int64_t HostStreamPendingBytes() { return g_pendingBytes.load(); }

void HostStreamStart(int64_t token, std::string url, std::string mime, int64_t length,
                     int64_t lastModified, std::string headers) {
  PostToPluginThread([=]() {
    auto it = g_streams.find(token);
    if (it == g_streams.end()) return;
    Stream* s = it->second;
    Instance* inst = FindInstance(s->instanceId);
    if (!inst || !inst->running) return;
    s->url = url;
    s->mime = mime.empty() ? "application/octet-stream" : mime;
    s->headers = headers;
    s->np.ndata = s;
    s->np.url = s->url.c_str();
    s->np.end = length > 0 && length <= UINT32_MAX ? static_cast<uint32_t>(length) : 0;
    s->np.lastmodified = static_cast<uint32_t>(lastModified / 1000);
    s->np.notifyData = s->notifyData;
    s->np.headers = s->headers.empty() ? nullptr : s->headers.c_str();
    uint16_t stype = NP_NORMAL;
    NPError err = g_pf.newstream(&inst->npp, const_cast<char*>(s->mime.c_str()), &s->np,
                                 false, &stype);
    if (err != NPERR_NO_ERROR) {
      LOGW("NPP_NewStream(%s) refused: %d", s->url.c_str(), err);
      java::CancelRequest(token);
      s->started = false;
      CloseStream(inst, s, NPRES_USER_BREAK);
      return;
    }
    s->started = true;
    s->stype = stype;
    if (stype == NP_ASFILE || stype == NP_ASFILEONLY) {
      s->asFilePath = HostDataDir() + "/stream-" + std::to_string(token) + ".tmp";
      s->asFile = fopen(s->asFilePath.c_str(), "wb");
    }
    SchedulePump(s, 0);
  });
}

void HostStreamData(int64_t token, std::vector<uint8_t> data) {
  g_pendingBytes += static_cast<int64_t>(data.size());
  PostToPluginThread([token, d = std::move(data)]() mutable {
    auto it = g_streams.find(token);
    if (it == g_streams.end()) {
      g_pendingBytes -= static_cast<int64_t>(d.size());
      return;
    }
    Stream* s = it->second;
    s->pending.push_back(std::move(d));
    SchedulePump(s, 0);
  });
}

void HostStreamEnd(int64_t token, NPReason reason) {
  PostToPluginThread([token, reason]() {
    auto it = g_streams.find(token);
    if (it == g_streams.end()) return;
    Stream* s = it->second;
    s->finished = true;
    s->endReason = reason;
    Instance* inst = FindInstance(s->instanceId);
    if (!inst) return;
    if (!s->started) {
      CloseStream(inst, s, reason == NPRES_DONE ? NPRES_NETWORK_ERR : reason);
      return;
    }
    SchedulePump(s, 0);
  });
}

}  // namespace fh
