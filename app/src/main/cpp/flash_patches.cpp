// Byte-verified in-memory fixes for known bugs in Adobe Flash Player 16.1.115 (armeabi-v7a).
// Each patch is applied only if the original bytes match exactly, so other Flash builds are
// left untouched. The APK / .so file on disk is never modified.
#include "common.h"
#include "elf_loader.h"
#include "symbol_resolver.h"

#include <stdlib.h>
#include <string.h>

#include <unistd.h>

#include <cstdint>

namespace fh {
namespace {

struct CodePatch {
  const char* name;
  uint32_t offset;
  uint8_t original[8];
  uint8_t replacement[8];
  size_t length;
};

const CodePatch kPatches[] = {
    // Click2Play: Flash parks instances in "click to play" (play-icon overlay) and releases
    // their memory; starting one on tap then dereferences the released player core through
    // a stale thread-local pointer and crashes (the same crash Firefox 55 has with AS3 games
    // such as Empires & Allies). Make the decision branch at +0x551e4e unconditional
    // ("bne start" -> "b start") so instances always start immediately via Flash's own
    // start routine, exactly like an instance with priority.
    {"autostart-instead-of-click2play", 0x551e4e, {0xbd, 0xd1}, {0xbd, 0xe7}, 2},
};

}  // namespace

void ApplyFlashPatches(uintptr_t base, size_t size) {
  // Debug aid: FLASHHOST_NOPATCH="name1,name2" (or "all") skips patches by name.
  const char* skip = getenv("FLASHHOST_NOPATCH");
  for (const CodePatch& p : kPatches) {
    if (p.offset + p.length > size) continue;
    if (skip && (strcmp(skip, "all") == 0 || strstr(skip, p.name))) {
      LOGW("Flash patch disabled by FLASHHOST_NOPATCH: %s", p.name);
      continue;
    }
    auto* where = reinterpret_cast<uint8_t*>(base + p.offset);
    if (memcmp(where, p.original, p.length) == 0) {
      memcpy(where, p.replacement, p.length);
      LOGI("Flash patch applied: %s (+0x%x)", p.name, p.offset);
    } else if (memcmp(where, p.replacement, p.length) == 0) {
      LOGI("Flash patch already present: %s", p.name);
    } else {
      LOGW("Flash patch skipped (different Flash build): %s", p.name);
    }
  }
}

// Flash for Android caps the ActionScript (MMgc) heap with built-in mobile limits: on the
// Galaxy J7 a 65 MB "soft" limit (crossing it suspends the content behind the play icon) and a
// 77 MB "hard" limit (crossing it aborts the content behind the info icon). Desktop Flash has
// no such caps, and Empires & Allies needs ~75 MB+ just to parse its settings XML. The limits
// can only be overridden from /data/data/mobi.browser.flashfox/oem.cfg, which other apps
// cannot write, so set them directly in the GCHeap singleton (Flash 16.1.115 only, verified by
// the instruction bytes of its oem.cfg HeapSoftLimit/HeapHardLimit parser).
void RaiseFlashHeapLimits(uintptr_t base) {
  auto* soft = reinterpret_cast<const uint16_t*>(base + 0x225b8c);  // ldr.w r3, [r1, #0x8e0]
  auto* hard = reinterpret_cast<const uint16_t*>(base + 0x225bcc);  // ldr.w r3, [r0, #0x8dc]
  if (soft[0] != 0xf8d1 || soft[1] != 0x38e0 || hard[0] != 0xf8d0 || hard[1] != 0x38dc) {
    LOGW("Flash heap limits: unknown build, not changed");
    return;
  }
  auto* heap = *reinterpret_cast<uint8_t**>(base + 0x77ac7c);
  if (!heap) return;
  // 3/4 of physical RAM, at least 512 MB, at most 3 GB (32-bit address space).
  uint64_t ram = static_cast<uint64_t>(sysconf(_SC_PHYS_PAGES)) * sysconf(_SC_PAGESIZE);
  uint64_t mb = ram / (1024 * 1024) * 3 / 4;
  if (mb < 512) mb = 512;
  if (mb > 3072) mb = 3072;
  uint32_t blocks = static_cast<uint32_t>(mb * 256);  // MMgc blocks are 4 KB
  auto* hardLimit = reinterpret_cast<volatile uint32_t*>(heap + 0x8dc);
  auto* softLimit = reinterpret_cast<volatile uint32_t*>(heap + 0x8e0);
  if (*hardLimit >= blocks && *softLimit >= blocks) return;
  LOGI("Flash heap limits: soft %u MB, hard %u MB -> %u MB", *softLimit / 256, *hardLimit / 256,
       blocks / 256);
  *hardLimit = blocks;
  *softLimit = blocks;
}

// Flash registers the native methods of two Java classes with JNIEnv::FindClass(), which only
// sees the class loader of the calling Java frame; on our plugin thread that is not the loader
// holding Flash's classes, so registration fails and the first native call (full screen view,
// video) aborts the process. Register Flash's own JNINativeMethod tables on the class objects
// handed out by ANPSystemInterface::loadJavaClass instead. Tables are verified by their method
// names, so a different Flash build is left alone.
void RegisterFlashNatives(JNIEnv* env, jclass cls, const char* className) {
  struct Table {
    const char* className;
    uint32_t offset;
    int count;
    const char* firstName;
    const char* lastName;
  };
  static const Table kTables[] = {
      {"com.adobe.flashplayer.FlashPaintSurface", 0x7563a0, 10, "nativeSurfaceCreated",
       "nativeTimerCallback"},
      {"com.adobe.flashruntime.shared.VideoView", 0x758098, 1, "nativeSetJavaViewReady",
       "nativeSetJavaViewReady"},
  };
  ElfImage* img = FlashImage();
  if (!img || !cls || !className) return;
  for (const Table& t : kTables) {
    if (strcmp(className, t.className) != 0) continue;
    auto* methods = reinterpret_cast<const JNINativeMethod*>(ElfBase(img) + t.offset);
    for (int i = 0; i < t.count; ++i) {
      if (!ElfContains(img, methods[i].name) || !ElfContains(img, methods[i].fnPtr) ||
          strncmp(methods[i].name, "native", 6) != 0 || methods[i].signature[0] != '(') {
        LOGW("Flash natives for %s: unknown build, not registered", className);
        return;
      }
    }
    if (strcmp(methods[0].name, t.firstName) != 0 ||
        strcmp(methods[t.count - 1].name, t.lastName) != 0) {
      LOGW("Flash natives for %s: unknown build, not registered", className);
      return;
    }
    if (env->RegisterNatives(cls, methods, t.count) != JNI_OK) {
      if (env->ExceptionCheck()) env->ExceptionClear();
      LOGW("RegisterNatives(%s) failed", className);
    } else {
      LOGI("registered %d Flash native methods on %s", t.count, className);
    }
    return;
  }
}

}  // namespace fh
