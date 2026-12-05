// Fallback implementations of symbols that 2012-era bionic exported but modern Android's
// libc no longer does (or that lived in private libraries). Only used when dlsym() on the
// real system library fails.
#include "symbol_resolver.h"

#include "common.h"

#include <ctype.h>
#include <malloc.h>
#include <pthread.h>
#include <signal.h>
#include <stdio.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

#include <unordered_map>

extern "C" int __cxa_atexit(void (*)(void*), void*, void*);

// Compiler-rt / libgcc helpers. We only take their addresses (the NDK links them statically
// into libflashhost.so), so the exact prototypes do not matter.
extern "C" {
void __aeabi_idiv();
void __aeabi_idivmod();
void __aeabi_uidiv();
void __aeabi_uidivmod();
void __aeabi_ldivmod();
void __aeabi_uldivmod();
void __aeabi_l2d();
void __aeabi_l2f();
void __aeabi_ul2d();
void __aeabi_ui2d();
void __aeabi_dadd();
void __aeabi_dmul();
void __aeabi_dcmplt();
}

namespace fh {
namespace {

// ---------------------------------------------------------------- MD5 (OpenSSL ABI) -------
// Layout must match OpenSSL's MD5_CTX (92 bytes) because Flash allocates it itself.
struct OsslMd5Ctx {
  uint32_t A, B, C, D;
  uint32_t Nl, Nh;
  uint32_t data[16];
  unsigned int num;
};
static_assert(sizeof(OsslMd5Ctx) == 92, "MD5_CTX layout");

inline uint32_t Rol(uint32_t x, int c) { return (x << c) | (x >> (32 - c)); }

void Md5Block(OsslMd5Ctx* c, const uint8_t* p) {
  static const uint32_t K[64] = {
      0xd76aa478, 0xe8c7b756, 0x242070db, 0xc1bdceee, 0xf57c0faf, 0x4787c62a, 0xa8304613,
      0xfd469501, 0x698098d8, 0x8b44f7af, 0xffff5bb1, 0x895cd7be, 0x6b901122, 0xfd987193,
      0xa679438e, 0x49b40821, 0xf61e2562, 0xc040b340, 0x265e5a51, 0xe9b6c7aa, 0xd62f105d,
      0x02441453, 0xd8a1e681, 0xe7d3fbc8, 0x21e1cde6, 0xc33707d6, 0xf4d50d87, 0x455a14ed,
      0xa9e3e905, 0xfcefa3f8, 0x676f02d9, 0x8d2a4c8a, 0xfffa3942, 0x8771f681, 0x6d9d6122,
      0xfde5380c, 0xa4beea44, 0x4bdecfa9, 0xf6bb4b60, 0xbebfbc70, 0x289b7ec6, 0xeaa127fa,
      0xd4ef3085, 0x04881d05, 0xd9d4d039, 0xe6db99e5, 0x1fa27cf8, 0xc4ac5665, 0xf4292244,
      0x432aff97, 0xab9423a7, 0xfc93a039, 0x655b59c3, 0x8f0ccc92, 0xffeff47d, 0x85845dd1,
      0x6fa87e4f, 0xfe2ce6e0, 0xa3014314, 0x4e0811a1, 0xf7537e82, 0xbd3af235, 0x2ad7d2bb,
      0xeb86d391};
  static const int R[64] = {7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22,
                            5, 9,  14, 20, 5, 9,  14, 20, 5, 9,  14, 20, 5, 9,  14, 20,
                            4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23,
                            6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21};
  uint32_t M[16];
  for (int i = 0; i < 16; ++i) {
    M[i] = static_cast<uint32_t>(p[i * 4]) | (static_cast<uint32_t>(p[i * 4 + 1]) << 8) |
           (static_cast<uint32_t>(p[i * 4 + 2]) << 16) |
           (static_cast<uint32_t>(p[i * 4 + 3]) << 24);
  }
  uint32_t a = c->A, b = c->B, cc = c->C, d = c->D;
  for (int i = 0; i < 64; ++i) {
    uint32_t f;
    int g;
    if (i < 16) {
      f = (b & cc) | (~b & d);
      g = i;
    } else if (i < 32) {
      f = (d & b) | (~d & cc);
      g = (5 * i + 1) & 15;
    } else if (i < 48) {
      f = b ^ cc ^ d;
      g = (3 * i + 5) & 15;
    } else {
      f = cc ^ (b | ~d);
      g = (7 * i) & 15;
    }
    uint32_t tmp = d;
    d = cc;
    cc = b;
    b = b + Rol(a + f + K[i] + M[g], R[i]);
    a = tmp;
  }
  c->A += a;
  c->B += b;
  c->C += cc;
  c->D += d;
}

extern "C" int fh_MD5_Init(OsslMd5Ctx* c) {
  memset(c, 0, sizeof(*c));
  c->A = 0x67452301;
  c->B = 0xefcdab89;
  c->C = 0x98badcfe;
  c->D = 0x10325476;
  return 1;
}

extern "C" int fh_MD5_Update(OsslMd5Ctx* c, const void* in, size_t len) {
  const uint8_t* p = static_cast<const uint8_t*>(in);
  uint8_t* buf = reinterpret_cast<uint8_t*>(c->data);
  uint64_t bits = (static_cast<uint64_t>(c->Nh) << 32 | c->Nl) + (static_cast<uint64_t>(len) << 3);
  c->Nl = static_cast<uint32_t>(bits);
  c->Nh = static_cast<uint32_t>(bits >> 32);
  while (len > 0) {
    size_t take = 64 - c->num;
    if (take > len) take = len;
    memcpy(buf + c->num, p, take);
    c->num += static_cast<unsigned>(take);
    p += take;
    len -= take;
    if (c->num == 64) {
      Md5Block(c, buf);
      c->num = 0;
    }
  }
  return 1;
}

extern "C" int fh_MD5_Final(unsigned char* md, OsslMd5Ctx* c) {
  uint32_t nl = c->Nl, nh = c->Nh;
  static const uint8_t pad[64] = {0x80};
  size_t padLen = (c->num < 56) ? (56 - c->num) : (120 - c->num);
  fh_MD5_Update(c, pad, padLen);
  uint8_t lenBytes[8];
  for (int i = 0; i < 4; ++i) {
    lenBytes[i] = static_cast<uint8_t>(nl >> (8 * i));
    lenBytes[4 + i] = static_cast<uint8_t>(nh >> (8 * i));
  }
  fh_MD5_Update(c, lenBytes, 8);
  uint32_t out[4] = {c->A, c->B, c->C, c->D};
  for (int i = 0; i < 4; ++i)
    for (int j = 0; j < 4; ++j) md[i * 4 + j] = static_cast<uint8_t>(out[i] >> (8 * j));
  memset(c, 0, sizeof(*c));
  return 1;
}

// ------------------------------------------------------------ old bionic data tables -----
// BSD ctype flag bits used by old bionic's <ctype.h> macros.
enum { kU = 0x01, kL = 0x02, kN = 0x04, kS = 0x08, kP = 0x10, kC = 0x20, kX = 0x40, kB = 0x80 };
char g_ctypeTable[257];
short g_tolowerTable[257];
short g_toupperTable[257];
const char* g_ctypePtr = g_ctypeTable;
const short* g_tolowerPtr = g_tolowerTable;
const short* g_toupperPtr = g_toupperTable;

struct TableInit {
  TableInit() {
    g_ctypeTable[0] = 0;
    g_tolowerTable[0] = -1;
    g_toupperTable[0] = -1;
    for (int c = 0; c < 256; ++c) {
      char f = 0;
      if (c < 128) {
        if (c >= 'A' && c <= 'Z') f |= kU | (c <= 'F' ? kX : 0);
        if (c >= 'a' && c <= 'z') f |= kL | (c <= 'f' ? kX : 0);
        if (c >= '0' && c <= '9') f |= kN | kX;
        if (c == ' ' || (c >= '\t' && c <= '\r')) f |= kS;
        if (c == ' ') f |= kB;
        if (c < 32 || c == 127) f |= kC;
        if (c > 32 && c < 127 && !((f & (kU | kL | kN)))) f |= kP;
      }
      g_ctypeTable[1 + c] = f;
      g_tolowerTable[1 + c] = static_cast<short>((c >= 'A' && c <= 'Z') ? c + 32 : c);
      g_toupperTable[1 + c] = static_cast<short>((c >= 'a' && c <= 'z') ? c - 32 : c);
    }
  }
} g_tableInit;

// --------------------------------------------------------------------- functions --------
extern "C" int fh_atomic_inc(volatile int* p) { return __sync_fetch_and_add(p, 1); }
extern "C" int fh_atomic_dec(volatile int* p) { return __sync_fetch_and_sub(p, 1); }
extern "C" int fh_atomic_cmpxchg(int oldv, int newv, volatile int* p) {
  return __sync_bool_compare_and_swap(p, oldv, newv) ? 0 : 1;
}
extern "C" int fh_atomic_swap(int newv, volatile int* p) { return __sync_lock_test_and_set(p, newv); }

extern "C" int fh_aeabi_atexit(void* obj, void (*dtor)(void*), void* dso) {
  return __cxa_atexit(dtor, obj, dso);
}
extern "C" void* fh_valloc(size_t n) { return memalign(static_cast<size_t>(getpagesize()), n); }
extern "C" sighandler_t fh_bsd_signal(int s, sighandler_t h) { return signal(s, h); }
extern "C" int fh_srget(FILE* fp) { return fgetc(fp); }
extern "C" int fh_swbuf(int c, FILE* fp) { return fputc(c, fp); }

extern "C" int fh_cond_timedwait_monotonic_np(pthread_cond_t* cond, pthread_mutex_t* mutex,
                                              const struct timespec* absMono) {
  struct timespec nowMono, nowReal;
  clock_gettime(CLOCK_MONOTONIC, &nowMono);
  clock_gettime(CLOCK_REALTIME, &nowReal);
  int64_t deltaNs = (static_cast<int64_t>(absMono->tv_sec) - nowMono.tv_sec) * 1000000000LL +
                    (absMono->tv_nsec - nowMono.tv_nsec);
  if (deltaNs < 0) deltaNs = 0;
  int64_t realNs = static_cast<int64_t>(nowReal.tv_sec) * 1000000000LL + nowReal.tv_nsec + deltaNs;
  struct timespec absReal;
  absReal.tv_sec = static_cast<time_t>(realNs / 1000000000LL);
  absReal.tv_nsec = static_cast<long>(realNs % 1000000000LL);
  return pthread_cond_timedwait(cond, mutex, &absReal);
}

// C++ EH personality routines. Flash never throws (it does not import __cxa_throw), so these
// are only reachable through a crash/unwind path; make that loud instead of jumping to 0.
extern "C" int fh_unwind_personality_stub() {
  LOGE("Flash reached a C++ unwind personality routine (unsupported) - aborting");
  abort();
}

uintptr_t g_stackChkGuard = 0x7a3c9e15u;
void* g_flashDsoHandle = &g_flashDsoHandle;

}  // namespace

void* LookupCompatShim(const char* name) {
  static const std::unordered_map<std::string, void*> kShims = {
      {"MD5_Init", reinterpret_cast<void*>(&fh_MD5_Init)},
      {"MD5_Update", reinterpret_cast<void*>(&fh_MD5_Update)},
      {"MD5_Final", reinterpret_cast<void*>(&fh_MD5_Final)},
      {"__atomic_inc", reinterpret_cast<void*>(&fh_atomic_inc)},
      {"__atomic_dec", reinterpret_cast<void*>(&fh_atomic_dec)},
      {"__atomic_cmpxchg", reinterpret_cast<void*>(&fh_atomic_cmpxchg)},
      {"__atomic_swap", reinterpret_cast<void*>(&fh_atomic_swap)},
      {"__aeabi_atexit", reinterpret_cast<void*>(&fh_aeabi_atexit)},
      {"valloc", reinterpret_cast<void*>(&fh_valloc)},
      {"bsd_signal", reinterpret_cast<void*>(&fh_bsd_signal)},
      {"__srget", reinterpret_cast<void*>(&fh_srget)},
      {"__swbuf", reinterpret_cast<void*>(&fh_swbuf)},
      {"pthread_cond_timedwait_monotonic_np",
       reinterpret_cast<void*>(&fh_cond_timedwait_monotonic_np)},
      {"_ctype_", reinterpret_cast<void*>(&g_ctypePtr)},
      {"_tolower_tab_", reinterpret_cast<void*>(&g_tolowerPtr)},
      {"_toupper_tab_", reinterpret_cast<void*>(&g_toupperPtr)},
      {"__stack_chk_guard", reinterpret_cast<void*>(&g_stackChkGuard)},
      {"__dso_handle", reinterpret_cast<void*>(&g_flashDsoHandle)},
      {"__gxx_personality_v0", reinterpret_cast<void*>(&fh_unwind_personality_stub)},
      {"__aeabi_unwind_cpp_pr0", reinterpret_cast<void*>(&fh_unwind_personality_stub)},
      {"__aeabi_unwind_cpp_pr1", reinterpret_cast<void*>(&fh_unwind_personality_stub)},
      {"__aeabi_idiv", reinterpret_cast<void*>(&__aeabi_idiv)},
      {"__aeabi_idivmod", reinterpret_cast<void*>(&__aeabi_idivmod)},
      {"__aeabi_uidiv", reinterpret_cast<void*>(&__aeabi_uidiv)},
      {"__aeabi_uidivmod", reinterpret_cast<void*>(&__aeabi_uidivmod)},
      {"__aeabi_ldivmod", reinterpret_cast<void*>(&__aeabi_ldivmod)},
      {"__aeabi_uldivmod", reinterpret_cast<void*>(&__aeabi_uldivmod)},
      {"__aeabi_l2d", reinterpret_cast<void*>(&__aeabi_l2d)},
      {"__aeabi_l2f", reinterpret_cast<void*>(&__aeabi_l2f)},
      {"__aeabi_ul2d", reinterpret_cast<void*>(&__aeabi_ul2d)},
      {"__aeabi_ui2d", reinterpret_cast<void*>(&__aeabi_ui2d)},
      {"__aeabi_dadd", reinterpret_cast<void*>(&__aeabi_dadd)},
      {"__aeabi_dmul", reinterpret_cast<void*>(&__aeabi_dmul)},
      {"__aeabi_dcmplt", reinterpret_cast<void*>(&__aeabi_dcmplt)},
  };
  auto it = kShims.find(name);
  return it == kShims.end() ? nullptr : it->second;
}

}  // namespace fh
