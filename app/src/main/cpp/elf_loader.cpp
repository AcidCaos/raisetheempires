#include "elf_loader.h"

#include "common.h"

#include <elf.h>
#include <errno.h>
#include <fcntl.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/prctl.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <unistd.h>

#include <algorithm>
#include <stdlib.h>

#ifndef R_ARM_NONE
#define R_ARM_NONE 0
#endif
#ifndef R_ARM_ABS32
#define R_ARM_ABS32 2
#endif
#ifndef R_ARM_REL32
#define R_ARM_REL32 3
#endif
#ifndef R_ARM_COPY
#define R_ARM_COPY 20
#endif
#ifndef R_ARM_GLOB_DAT
#define R_ARM_GLOB_DAT 21
#endif
#ifndef R_ARM_JUMP_SLOT
#define R_ARM_JUMP_SLOT 22
#endif
#ifndef R_ARM_RELATIVE
#define R_ARM_RELATIVE 23
#endif
#ifndef PT_ARM_EXIDX
#define PT_ARM_EXIDX 0x70000001
#endif
#ifndef PR_SET_VMA
#define PR_SET_VMA 0x53564d41
#define PR_SET_VMA_ANON_NAME 0
#endif
#ifndef MFD_CLOEXEC
#define MFD_CLOEXEC 0x0001U
#endif

namespace fh {

struct ElfImage {
  std::string path;
  uintptr_t mapStart = 0;
  size_t mapSize = 0;
  Elf32_Addr bias = 0;
  const Elf32_Dyn* dynamic = nullptr;
  const Elf32_Sym* symtab = nullptr;
  const char* strtab = nullptr;
  const uint32_t* bucket = nullptr;
  const uint32_t* chain = nullptr;
  uint32_t nbucket = 0;
  uint32_t nchain = 0;
  const Elf32_Rel* rel = nullptr;
  size_t relCount = 0;
  const Elf32_Rel* pltRel = nullptr;
  size_t pltRelCount = 0;
  Elf32_Addr initFunc = 0;
  const Elf32_Addr* initArray = nullptr;
  size_t initArrayCount = 0;
  std::vector<std::string> needed;
  bool textRel = false;
  bool initialized = false;
};

namespace {

#if !defined(__arm__)
#warning "FlashHost ELF loader only supports 32-bit ARM; build with abiFilters armeabi-v7a."
#endif

size_t PageSize() {
  static size_t ps = static_cast<size_t>(sysconf(_SC_PAGESIZE));
  return ps;
}
uintptr_t PageStart(uintptr_t x) { return x & ~(PageSize() - 1); }
uintptr_t PageEnd(uintptr_t x) { return PageStart(x + PageSize() - 1); }

int ProtFromFlags(Elf32_Word f) {
  int p = 0;
  if (f & PF_R) p |= PROT_READ;
  if (f & PF_W) p |= PROT_WRITE;
  if (f & PF_X) p |= PROT_EXEC;
  return p;
}

uint32_t ElfHash(const char* name) {
  uint32_t h = 0, g;
  while (*name) {
    h = (h << 4) + static_cast<unsigned char>(*name++);
    g = h & 0xf0000000u;
    h ^= g >> 24;
    h &= ~g;
  }
  return h;
}

// Make [start, start+len) executable. First try mprotect() on the anonymous pages (needs the
// SELinux "execmem" permission). If that is denied, copy the bytes into a memfd and map it
// back over the same address as a file-backed R-X mapping (the trick ART's JIT uses).
bool MakeExecutable(uintptr_t start, size_t len, int prot, const char* name, bool* usedMemfd) {
  if (mprotect(reinterpret_cast<void*>(start), len, prot) == 0) {
    __builtin___clear_cache(reinterpret_cast<char*>(start), reinterpret_cast<char*>(start + len));
    return true;
  }
  int savedErrno = errno;
  LOGW("mprotect(PROT_EXEC) failed (%s); trying memfd mapping", strerror(savedErrno));
  int fd = static_cast<int>(syscall(__NR_memfd_create, name, MFD_CLOEXEC));
  if (fd < 0) {
    LOGE("memfd_create failed: %s", strerror(errno));
    return false;
  }
  bool ok = ftruncate(fd, static_cast<off_t>(len)) == 0;
  size_t done = 0;
  while (ok && done < len) {
    ssize_t w = pwrite(fd, reinterpret_cast<const char*>(start) + done, len - done,
                       static_cast<off_t>(done));
    if (w <= 0) ok = false;
    else done += static_cast<size_t>(w);
  }
  if (ok) {
    void* m = mmap(reinterpret_cast<void*>(start), len, prot, MAP_PRIVATE | MAP_FIXED, fd, 0);
    ok = (m != MAP_FAILED);
    if (!ok) LOGE("memfd mmap failed: %s", strerror(errno));
  }
  close(fd);
  if (ok) {
    __builtin___clear_cache(reinterpret_cast<char*>(start), reinterpret_cast<char*>(start + len));
    *usedMemfd = true;
  }
  return ok;
}

bool ParseDynamic(ElfImage* img, std::string* error) {
  size_t relSz = 0, pltRelSz = 0, initArraySz = 0;
  Elf32_Sword pltRelType = DT_REL;
  std::vector<Elf32_Word> neededOffsets;
  for (const Elf32_Dyn* d = img->dynamic; d->d_tag != DT_NULL; ++d) {
    Elf32_Addr ptr = img->bias + d->d_un.d_ptr;
    switch (d->d_tag) {
      case DT_STRTAB: img->strtab = reinterpret_cast<const char*>(ptr); break;
      case DT_SYMTAB: img->symtab = reinterpret_cast<const Elf32_Sym*>(ptr); break;
      case DT_HASH: {
        const uint32_t* h = reinterpret_cast<const uint32_t*>(ptr);
        img->nbucket = h[0];
        img->nchain = h[1];
        img->bucket = h + 2;
        img->chain = h + 2 + img->nbucket;
        break;
      }
      case DT_REL: img->rel = reinterpret_cast<const Elf32_Rel*>(ptr); break;
      case DT_RELSZ: relSz = d->d_un.d_val; break;
      case DT_JMPREL: img->pltRel = reinterpret_cast<const Elf32_Rel*>(ptr); break;
      case DT_PLTRELSZ: pltRelSz = d->d_un.d_val; break;
      case DT_PLTREL: pltRelType = d->d_un.d_val; break;
      case DT_INIT: img->initFunc = ptr; break;
      case DT_INIT_ARRAY: img->initArray = reinterpret_cast<const Elf32_Addr*>(ptr); break;
      case DT_INIT_ARRAYSZ: initArraySz = d->d_un.d_val; break;
      case DT_NEEDED: neededOffsets.push_back(d->d_un.d_val); break;
      case DT_TEXTREL: img->textRel = true; break;
      case DT_FLAGS:
        if (d->d_un.d_val & DF_TEXTREL) img->textRel = true;
        break;
      case DT_RELA:
      case DT_RELASZ:
        *error = "DT_RELA relocations are not supported on ARM32";
        return false;
      default:
        break;
    }
  }
  if (!img->strtab || !img->symtab) {
    *error = "missing DT_STRTAB/DT_SYMTAB";
    return false;
  }
  if (!img->bucket) {
    *error = "missing DT_HASH (GNU hash only is not supported)";
    return false;
  }
  if (pltRelType != DT_REL) {
    *error = "DT_PLTREL is not DT_REL";
    return false;
  }
  img->relCount = relSz / sizeof(Elf32_Rel);
  img->pltRelCount = pltRelSz / sizeof(Elf32_Rel);
  img->initArrayCount = initArraySz / sizeof(Elf32_Addr);
  for (Elf32_Word off : neededOffsets) img->needed.emplace_back(img->strtab + off);
  return true;
}

bool Relocate(ElfImage* img, const Elf32_Rel* rels, size_t count, const ImportResolver& resolve,
              std::vector<void*>& cache, std::vector<uint8_t>& cacheValid, ElfLoadStats* stats,
              std::string* error) {
  for (size_t i = 0; i < count; ++i) {
    const Elf32_Rel& r = rels[i];
    uint32_t type = ELF32_R_TYPE(r.r_info);
    uint32_t symIdx = ELF32_R_SYM(r.r_info);
    Elf32_Addr* where = reinterpret_cast<Elf32_Addr*>(img->bias + r.r_offset);
    Elf32_Addr S = 0;

    if (type == R_ARM_NONE) continue;

    if (symIdx != 0) {
      if (symIdx < cache.size() && cacheValid[symIdx]) {
        S = reinterpret_cast<Elf32_Addr>(cache[symIdx]);
      } else {
        const Elf32_Sym& sym = img->symtab[symIdx];
        const char* name = img->strtab + sym.st_name;
        int bind = ELF32_ST_BIND(sym.st_info);
        if (sym.st_shndx != SHN_UNDEF) {
          // Defined inside the library itself (we bind symbolically).
          S = img->bias + sym.st_value;
        } else {
          int symType = ELF32_ST_TYPE(sym.st_info);
          bool isFunc = (type == R_ARM_JUMP_SLOT) || symType == STT_FUNC ||
                        (symType == STT_NOTYPE && type != R_ARM_ABS32);
          void* addr = resolve(name, isFunc, bind == STB_WEAK);
          if (addr) stats->importsResolved++;
          else if (bind != STB_WEAK) {
            stats->importsStubbed++;
            LOGW("unresolved import %s -> NULL", name);
          }
          S = reinterpret_cast<Elf32_Addr>(addr);
        }
        if (symIdx < cache.size()) {
          cache[symIdx] = reinterpret_cast<void*>(S);
          cacheValid[symIdx] = 1;
        }
      }
    }

    switch (type) {
      case R_ARM_ABS32: *where += S; break;
      case R_ARM_GLOB_DAT:
      case R_ARM_JUMP_SLOT: *where = S; break;
      case R_ARM_RELATIVE: *where += img->bias; break;
      case R_ARM_REL32: *where += S - reinterpret_cast<Elf32_Addr>(where); break;
      case R_ARM_COPY:
        *error = "R_ARM_COPY in a shared object";
        return false;
      default:
        *error = "unsupported relocation type " + std::to_string(type);
        return false;
    }
    stats->relocations++;
  }
  return true;
}

}  // namespace

ElfImage* ElfLoad(const char* path, const ImportResolver& resolve, std::string* error,
                  ElfLoadStats* stats, const PreProtectHook& beforeProtect) {
  ElfLoadStats localStats;
  if (!stats) stats = &localStats;

  int fd = open(path, O_RDONLY | O_CLOEXEC);
  if (fd < 0) {
    *error = std::string("open failed: ") + strerror(errno);
    return nullptr;
  }
  struct stat st;
  if (fstat(fd, &st) != 0 || st.st_size < static_cast<off_t>(sizeof(Elf32_Ehdr))) {
    close(fd);
    *error = "stat failed or file too small";
    return nullptr;
  }
  size_t fileSize = static_cast<size_t>(st.st_size);
  void* fileMap = mmap(nullptr, fileSize, PROT_READ, MAP_PRIVATE, fd, 0);
  close(fd);
  if (fileMap == MAP_FAILED) {
    *error = std::string("mmap(file) failed: ") + strerror(errno);
    return nullptr;
  }
  const uint8_t* file = static_cast<const uint8_t*>(fileMap);
  struct FileUnmapper {
    void* p;
    size_t n;
    ~FileUnmapper() { munmap(p, n); }
  } unmapper{fileMap, fileSize};

  const Elf32_Ehdr* eh = reinterpret_cast<const Elf32_Ehdr*>(file);
  if (memcmp(eh->e_ident, ELFMAG, SELFMAG) != 0 || eh->e_ident[EI_CLASS] != ELFCLASS32 ||
      eh->e_ident[EI_DATA] != ELFDATA2LSB) {
    *error = "not a 32-bit little-endian ELF file";
    return nullptr;
  }
  if (eh->e_machine != EM_ARM || eh->e_type != ET_DYN) {
    *error = "not an ARM shared object";
    return nullptr;
  }
  if (eh->e_phoff + eh->e_phnum * sizeof(Elf32_Phdr) > fileSize) {
    *error = "bad program header table";
    return nullptr;
  }
  const Elf32_Phdr* ph = reinterpret_cast<const Elf32_Phdr*>(file + eh->e_phoff);

  uintptr_t minV = UINTPTR_MAX, maxV = 0;
  for (int i = 0; i < eh->e_phnum; ++i) {
    if (ph[i].p_type != PT_LOAD) continue;
    minV = std::min<uintptr_t>(minV, PageStart(ph[i].p_vaddr));
    maxV = std::max<uintptr_t>(maxV, PageEnd(ph[i].p_vaddr + ph[i].p_memsz));
  }
  if (minV >= maxV) {
    *error = "no PT_LOAD segments";
    return nullptr;
  }

  auto* img = new ElfImage();
  img->path = path;
  img->mapSize = maxV - minV;
  void* base = mmap(nullptr, img->mapSize, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS,
                    -1, 0);
  if (base == MAP_FAILED) {
    *error = std::string("mmap(reserve) failed: ") + strerror(errno);
    delete img;
    return nullptr;
  }
  img->mapStart = reinterpret_cast<uintptr_t>(base);
  img->bias = static_cast<Elf32_Addr>(img->mapStart - minV);
  // Name the region so tombstones show "[anon:libflashplayer.so]" instead of "<anonymous>".
  prctl(PR_SET_VMA, PR_SET_VMA_ANON_NAME, base, img->mapSize, "libflashplayer.so");

  for (int i = 0; i < eh->e_phnum; ++i) {
    const Elf32_Phdr& p = ph[i];
    if (p.p_type == PT_LOAD) {
      if (p.p_offset + p.p_filesz > fileSize) {
        *error = "segment outside file";
        munmap(base, img->mapSize);
        delete img;
        return nullptr;
      }
      memcpy(reinterpret_cast<void*>(img->bias + p.p_vaddr), file + p.p_offset, p.p_filesz);
    } else if (p.p_type == PT_DYNAMIC) {
      img->dynamic = reinterpret_cast<const Elf32_Dyn*>(img->bias + p.p_vaddr);
    }
  }
  if (!img->dynamic) {
    *error = "no PT_DYNAMIC";
    munmap(base, img->mapSize);
    delete img;
    return nullptr;
  }
  if (!ParseDynamic(img, error)) {
    munmap(base, img->mapSize);
    delete img;
    return nullptr;
  }
  stats->hadTextRelocations = img->textRel;

  std::vector<void*> cache(img->nchain, nullptr);
  std::vector<uint8_t> cacheValid(img->nchain, 0);
  if (!Relocate(img, img->rel, img->relCount, resolve, cache, cacheValid, stats, error) ||
      !Relocate(img, img->pltRel, img->pltRelCount, resolve, cache, cacheValid, stats, error)) {
    munmap(base, img->mapSize);
    delete img;
    return nullptr;
  }

  if (beforeProtect) beforeProtect(img->mapStart, img->mapSize);

  // Debug aid: FLASHHOST_TRAP=<hex offset> plants a Thumb UDF at that code offset so the
  // crash handler reports who calls it (used to reverse-engineer Flash's state machine).
  if (const char* trap = getenv("FLASHHOST_TRAP")) {
    uintptr_t off = strtoul(trap, nullptr, 16);
    if (off && off < img->mapSize) {
      *reinterpret_cast<uint16_t*>(img->bias + off) = 0xde00;  // udf #0 (Thumb)
      LOGW("debug trap planted at libflashplayer.so+0x%lx", static_cast<unsigned long>(off));
    }
  }

  // Final protections. Text relocations are already applied, so code never needs W+X.
  for (int i = 0; i < eh->e_phnum; ++i) {
    const Elf32_Phdr& p = ph[i];
    if (p.p_type != PT_LOAD) continue;
    uintptr_t s = PageStart(img->bias + p.p_vaddr);
    uintptr_t e = PageEnd(img->bias + p.p_vaddr + p.p_memsz);
    int prot = ProtFromFlags(p.p_flags);
    if (prot & PROT_EXEC) {
      if (!MakeExecutable(s, e - s, prot, "libflashplayer.so", &stats->usedMemfdForCode)) {
        *error = "could not make code executable (SELinux execmem/memfd both denied?)";
        munmap(base, img->mapSize);
        delete img;
        return nullptr;
      }
    } else if (mprotect(reinterpret_cast<void*>(s), e - s, prot) != 0) {
      LOGW("mprotect(data) failed: %s", strerror(errno));
    }
  }
  for (int i = 0; i < eh->e_phnum; ++i) {
    if (ph[i].p_type == PT_GNU_RELRO) {
      uintptr_t s = PageStart(img->bias + ph[i].p_vaddr);
      uintptr_t e = PageStart(img->bias + ph[i].p_vaddr + ph[i].p_memsz);
      if (e > s) mprotect(reinterpret_cast<void*>(s), e - s, PROT_READ);
    }
  }

  LOGI("loaded %s at 0x%08x-0x%08x (bias 0x%08x) relocs=%d imports=%d unresolved=%d textrel=%d "
       "memfd=%d",
       path, static_cast<unsigned>(img->mapStart),
       static_cast<unsigned>(img->mapStart + img->mapSize), static_cast<unsigned>(img->bias),
       stats->relocations, stats->importsResolved, stats->importsStubbed,
       stats->hadTextRelocations, stats->usedMemfdForCode);
  return img;
}

void ElfRunInitializers(ElfImage* img) {
  if (img->initialized) return;
  img->initialized = true;
  if (img->initFunc) {
    LOGD("calling DT_INIT %p", reinterpret_cast<void*>(img->initFunc));
    reinterpret_cast<void (*)()>(img->initFunc)();
  }
  for (size_t i = 0; i < img->initArrayCount; ++i) {
    Elf32_Addr f = img->initArray[i];
    if (f == 0 || f == static_cast<Elf32_Addr>(-1)) continue;
    reinterpret_cast<void (*)(int, char**, char**)>(f)(0, nullptr, environ);
  }
  LOGI("ran %zu initializers", img->initArrayCount);
}

void* ElfFindSymbol(const ElfImage* img, const char* name) {
  if (!img || !img->bucket) return nullptr;
  uint32_t h = ElfHash(name) % img->nbucket;
  for (uint32_t i = img->bucket[h]; i != 0 && i < img->nchain; i = img->chain[i]) {
    const Elf32_Sym& s = img->symtab[i];
    if (s.st_shndx != SHN_UNDEF && strcmp(img->strtab + s.st_name, name) == 0) {
      return reinterpret_cast<void*>(img->bias + s.st_value);
    }
  }
  return nullptr;
}

bool ElfContains(const ElfImage* img, const void* addr) {
  uintptr_t a = reinterpret_cast<uintptr_t>(addr);
  return img && a >= img->mapStart && a < img->mapStart + img->mapSize;
}

uintptr_t ElfBase(const ElfImage* img) { return img ? img->mapStart : 0; }

const std::vector<std::string>& ElfNeeded(const ElfImage* img) { return img->needed; }

}  // namespace fh
