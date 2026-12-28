#include "KototoroMapping.h"

#include <cerrno>
#include <cstdint>
#include <cstring>
#include <dlfcn.h>
#include <mach-o/loader.h>
#include <mach-o/nlist.h>
#include <mach/mach.h>
#include <mutex>
#include <os/log.h>
#include <sys/mman.h>
#include <unistd.h>

/// Only its address is used, to find the library it is in.
extern "C" void litert_lm_engine_create();

namespace {

void *map_file(void *address, size_t length, int protection, int flags, int file, off_t offset) {
    void *result = mmap(address, length, protection, flags, file, offset);
    const bool writable_copy = file >= 0 && (flags & MAP_PRIVATE) && !(flags & (MAP_ANON | MAP_FIXED)) &&
                               protection == (PROT_READ | PROT_WRITE);
    if (result != MAP_FAILED || errno != ENOMEM || !writable_copy) return result;
    result = mmap(address, length, PROT_READ, flags, file, offset);
    const int error = errno;
    os_log(OS_LOG_DEFAULT, "Mapping %zu bytes read-only: %{public}s", length,
           result == MAP_FAILED ? strerror(error) : "ok");
    errno = error;
    return result;
}

/// Points one imported address at [map_file]. The linker's table is read-only once the library is loaded.
bool replace(void **pointer) {
    const auto page_size = static_cast<uintptr_t>(getpagesize());
    const auto page = reinterpret_cast<vm_address_t>(pointer) & ~(page_size - 1);
    vm_address_t region = page;
    vm_size_t region_size = 0;
    vm_region_basic_info_data_64_t info{};
    mach_msg_type_number_t count = VM_REGION_BASIC_INFO_COUNT_64;
    mach_port_t object = MACH_PORT_NULL;
    if (vm_region_64(mach_task_self(), &region, &region_size, VM_REGION_BASIC_INFO_64,
                     reinterpret_cast<vm_region_info_t>(&info), &count, &object) != KERN_SUCCESS) return false;
    const bool writable = info.protection & VM_PROT_WRITE;
    if (!writable && vm_protect(mach_task_self(), page, page_size, false,
                                VM_PROT_READ | VM_PROT_WRITE | VM_PROT_COPY) != KERN_SUCCESS) return false;
    __atomic_store_n(pointer, reinterpret_cast<void *>(&map_file), __ATOMIC_RELEASE);
    if (!writable) vm_protect(mach_task_self(), page, page_size, false, info.protection);
    return true;
}

/// Replaces the addresses of mmap that the library at [header] imports.
bool replace_imports(const mach_header_64 *header) {
    if (header->magic != MH_MAGIC_64) return false;
    const segment_command_64 *text = nullptr, *linkedit = nullptr;
    const symtab_command *symbols = nullptr;
    const dysymtab_command *dynamic_symbols = nullptr;
    const auto *commands = reinterpret_cast<const uint8_t *>(header + 1);
    const uint8_t *next = commands;
    for (uint32_t i = 0; i < header->ncmds; i++) {
        const auto *command = reinterpret_cast<const load_command *>(next);
        if (command->cmd == LC_SEGMENT_64) {
            const auto *segment = reinterpret_cast<const segment_command_64 *>(command);
            if (strncmp(segment->segname, SEG_TEXT, 16) == 0) text = segment;
            if (strncmp(segment->segname, SEG_LINKEDIT, 16) == 0) linkedit = segment;
        } else if (command->cmd == LC_SYMTAB) {
            symbols = reinterpret_cast<const symtab_command *>(command);
        } else if (command->cmd == LC_DYSYMTAB) {
            dynamic_symbols = reinterpret_cast<const dysymtab_command *>(command);
        }
        next += command->cmdsize;
    }
    if (text == nullptr || linkedit == nullptr || symbols == nullptr || dynamic_symbols == nullptr) return false;
    const uintptr_t slide = reinterpret_cast<uintptr_t>(header) - text->vmaddr;
    const uintptr_t file_base = slide + linkedit->vmaddr - linkedit->fileoff;
    const auto *table = reinterpret_cast<const nlist_64 *>(file_base + symbols->symoff);
    const auto *names = reinterpret_cast<const char *>(file_base + symbols->stroff);
    const auto *indirect = reinterpret_cast<const uint32_t *>(file_base + dynamic_symbols->indirectsymoff);

    bool found = false;
    next = commands;
    for (uint32_t i = 0; i < header->ncmds; i++) {
        const auto *command = reinterpret_cast<const load_command *>(next);
        next += command->cmdsize;
        if (command->cmd != LC_SEGMENT_64) continue;
        const auto *segment = reinterpret_cast<const segment_command_64 *>(command);
        const auto *sections = reinterpret_cast<const section_64 *>(segment + 1);
        for (uint32_t j = 0; j < segment->nsects; j++) {
            const section_64 &section = sections[j];
            const uint32_t type = section.flags & SECTION_TYPE;
            if (type != S_NON_LAZY_SYMBOL_POINTERS && type != S_LAZY_SYMBOL_POINTERS) continue;
            auto **pointers = reinterpret_cast<void **>(slide + section.addr);
            for (uint64_t k = 0; k < section.size / sizeof(void *); k++) {
                const uint32_t symbol = indirect[section.reserved1 + k];
                if (symbol & (INDIRECT_SYMBOL_LOCAL | INDIRECT_SYMBOL_ABS)) continue;
                if (strcmp(names + table[symbol].n_un.n_strx, "_mmap") == 0) found |= replace(pointers + k);
            }
        }
    }
    return found;
}

}  // namespace

bool ktr_allow_read_only_weights(void) {
    static std::mutex mutex;
    static bool done = false;
    const std::lock_guard<std::mutex> lock(mutex);
    if (done) return true;
    Dl_info info{};
    if (dladdr(reinterpret_cast<const void *>(&litert_lm_engine_create), &info) == 0 || info.dli_fbase == nullptr) return false;
    done = replace_imports(static_cast<const mach_header_64 *>(info.dli_fbase));
    return done;
}
