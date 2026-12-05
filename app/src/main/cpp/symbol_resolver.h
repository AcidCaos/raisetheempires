#pragma once

namespace fh {

struct ElfImage;

// Resolves one undefined symbol of libflashplayer.so. Never returns nullptr for strong
// symbols: unknown functions get a logging stub, unknown data gets a zeroed block.
void* ResolveFlashImport(const char* name, bool isFunction, bool isWeak);

// Lets Flash's own dlopen("libflashplayer.so") / dlsym() calls find the private image.
void SetFlashImage(ElfImage* image);
ElfImage* FlashImage();

// compat_shims.cpp
void* LookupCompatShim(const char* name);

}  // namespace fh
