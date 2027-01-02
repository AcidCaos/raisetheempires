// Minimal private ELF loader for 32-bit ARM shared objects.
//
// Why: Adobe's libflashplayer.so (2012-era NDK) has TEXT RELOCATIONS and links against
// private platform libraries (libstagefright, libutils, libui). Android's linker refuses
// text relocations for any app targeting API >= 23 and hides private libraries from apps,
// so System.loadLibrary()/dlopen() cannot load it on modern Android. Firefox solved this with
// its own linker ("GeckoLinker"); we do the same here.
#pragma once

#include <cstddef>
#include <cstdint>
#include <functional>
#include <string>
#include <vector>

namespace fh {

struct ElfImage;

// name, isFunction, isWeak -> address (nullptr = unresolved)
using ImportResolver = std::function<void*(const char* name, bool isFunction, bool isWeak)>;

struct ElfLoadStats {
  int relocations = 0;
  int importsResolved = 0;
  int importsStubbed = 0;
  bool hadTextRelocations = false;
  bool usedMemfdForCode = false;
};

// Called after relocation, while the code is still writable (before it is made R-X).
using PreProtectHook = std::function<void(uintptr_t base, size_t size)>;

ElfImage* ElfLoad(const char* path, const ImportResolver& resolve, std::string* error,
                  ElfLoadStats* stats, const PreProtectHook& beforeProtect = nullptr);
void ElfRunInitializers(ElfImage* image);
void* ElfFindSymbol(const ElfImage* image, const char* name);
bool ElfContains(const ElfImage* image, const void* addr);
uintptr_t ElfBase(const ElfImage* image);
const std::vector<std::string>& ElfNeeded(const ElfImage* image);

}  // namespace fh
