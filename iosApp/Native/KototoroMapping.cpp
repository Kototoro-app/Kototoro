#include "KototoroMapping.h"

#include <algorithm>
#include <cerrno>
#include <cstdint>
#include <cstring>
#include <dlfcn.h>
#include <fcntl.h>
#include <mach-o/loader.h>
#include <mach-o/nlist.h>
#include <mach/mach.h>
#include <mutex>
#include <os/log.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>
#include <vector>

/// Only its address is used, to find the library it is in.
extern "C" void litert_lm_engine_create();

namespace {

/// A part of the model file that is mapped, and the calls that were given addresses in it.
struct Region {
    uint8_t *base;
    size_t length;
    off_t offset;
    /// Kept without uses: the mapping of the whole file.
    bool whole;
    struct Use {
        void *address;
        size_t length;
    };
    std::vector<Use> uses;
};

/// Guards everything below.
std::mutex mutex;
bool has_model = false;
dev_t model_device;
ino_t model_file;
std::vector<Region> regions;
size_t failed_length = 0;
size_t failed_largest_free = 0;

/// Maps a file, read-only if a writable mapping is refused.
void *map_any(size_t length, int protection, int flags, int file, off_t offset) {
    void *result = mmap(nullptr, length, protection, flags, file, offset);
    if (result != MAP_FAILED || errno != ENOMEM || !(protection & PROT_WRITE)) return result;
    return mmap(nullptr, length, PROT_READ, flags, file, offset);
}

size_t round_to_pages(size_t length) {
    const auto page = static_cast<size_t>(getpagesize());
    return (length + page - 1) & ~(page - 1);
}

/// The end of the app's addresses, and the longest free range below it.
void measure_addresses(uint64_t &limit, uint64_t &largest) {
    limit = 0;
    largest = 0;
    task_vm_info_data_t info{};
    mach_msg_type_number_t info_count = TASK_VM_INFO_COUNT;
    if (task_info(mach_task_self(), TASK_VM_INFO, reinterpret_cast<task_info_t>(&info), &info_count) != KERN_SUCCESS) return;
    limit = info.max_address;
    uint64_t free_from = info.min_address;
    while (free_from < limit) {
        auto address = static_cast<vm_address_t>(free_from);
        vm_size_t size = 0;
        natural_t depth = 0;
        vm_region_submap_info_data_64_t region{};
        mach_msg_type_number_t count = VM_REGION_SUBMAP_INFO_COUNT_64;
        const bool found = vm_region_recurse_64(mach_task_self(), &address, &size, &depth,
                                                reinterpret_cast<vm_region_recurse_info_t>(&region), &count) == KERN_SUCCESS;
        const uint64_t next = found ? std::min<uint64_t>(address, limit) : limit;
        if (next > free_from) largest = std::max(largest, next - free_from);
        if (!found || size == 0) break;
        free_from = std::max<uint64_t>(free_from, static_cast<uint64_t>(address) + size);
    }
}

/// Remembers the longest mapping that no free range was left for. [mutex] must be held.
void note_failure(size_t length, int error) {
    if (error != ENOMEM || length <= failed_length) return;
    uint64_t limit = 0, largest = 0;
    measure_addresses(limit, largest);
    failed_length = length;
    failed_largest_free = largest;
    os_log_error(OS_LOG_DEFAULT, "No addresses for %zu bytes: the longest free range is %llu of %llu", length, largest,
                 limit);
}

/// Addresses of the part of the model file from [offset] in what is mapped already. [mutex] must be held.
void *share(size_t length, off_t offset) {
    for (auto &region : regions) {
        if (offset < region.offset) continue;
        const auto start = static_cast<size_t>(offset - region.offset);
        if (start >= region.length || length > region.length - start) continue;
        void *address = region.base + start;
        region.uses.push_back({address, length});
        return address;
    }
    return nullptr;
}

/// LiteRT's mmap. Its private mappings of the model are never written to, so they can be the same addresses.
void *map_file(void *address, size_t length, int protection, int flags, int file, off_t offset) {
    const bool is_private_file = file >= 0 && address == nullptr && length > 0 && !(flags & (MAP_ANON | MAP_FIXED)) &&
                                 !(protection & PROT_EXEC) && ((flags & MAP_PRIVATE) || !(protection & PROT_WRITE));
    struct stat status{};
    if (is_private_file && offset >= 0 && offset % getpagesize() == 0 && fstat(file, &status) == 0) {
        const std::lock_guard<std::mutex> lock(mutex);
        if (has_model && status.st_dev == model_device && status.st_ino == model_file) {
            const size_t rounded = round_to_pages(length);
            if (void *shared = share(rounded, offset)) return shared;
            void *result = map_any(length, protection, flags, file, offset);
            const int error = errno;
            if (result == MAP_FAILED) {
                note_failure(length, error);
            } else {
                regions.push_back(Region{static_cast<uint8_t *>(result), rounded, offset, false, {{result, rounded}}});
            }
            errno = error;
            return result;
        }
    }
    void *result = mmap(address, length, protection, flags, file, offset);
    if (result == MAP_FAILED) {
        const int error = errno;
        {
            const std::lock_guard<std::mutex> lock(mutex);
            note_failure(length, error);
        }
        errno = error;
    }
    return result;
}

/// LiteRT's munmap, which must not take addresses from another use of the same part of the file.
int unmap_file(void *address, size_t length) {
    {
        const std::lock_guard<std::mutex> lock(mutex);
        const auto *start = static_cast<uint8_t *>(address);
        const auto region = std::find_if(regions.begin(), regions.end(), [start](const Region &region) {
            return start >= region.base && start < region.base + region.length;
        });
        if (region != regions.end()) {
            const size_t rounded = round_to_pages(length);
            const auto use = std::find_if(region->uses.begin(), region->uses.end(), [=](const Region::Use &use) {
                return use.address == address && use.length == rounded;
            });
            // Only a part of a use: its addresses stay taken until the rest of the file's are given back.
            if (use == region->uses.end()) return 0;
            region->uses.erase(use);
            if (region->whole || !region->uses.empty()) return 0;
            const Region last = *region;
            regions.erase(region);
            return munmap(last.base, last.length);
        }
    }
    return munmap(address, length);
}

/// Points one imported address at [function]. The linker's table is read-only once the library is loaded.
bool replace(void **pointer, void *function) {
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
    __atomic_store_n(pointer, function, __ATOMIC_RELEASE);
    if (!writable) vm_protect(mach_task_self(), page, page_size, false, info.protection);
    return true;
}

/// Replaces the addresses of mmap and munmap that the library at [header] imports. Both or neither may be used: a
/// mapping that is shared must not be removed by the system's munmap, so that one is replaced first.
bool replace_import(const mach_header_64 *header, const char *name, void *function) {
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
                if (strcmp(names + table[symbol].n_un.n_strx, name) == 0) found |= replace(pointers + k, function);
            }
        }
    }
    return found;
}

/// Whether LiteRT's calls reach this code. They are redirected the first time. [mutex] must be held.
bool cover() {
    static bool done = false;
    if (done) return true;
    Dl_info info{};
    if (dladdr(reinterpret_cast<const void *>(&litert_lm_engine_create), &info) == 0 || info.dli_fbase == nullptr) return false;
    const auto *header = static_cast<const mach_header_64 *>(info.dli_fbase);
    done = replace_import(header, "_munmap", reinterpret_cast<void *>(&unmap_file)) &&
           replace_import(header, "_mmap", reinterpret_cast<void *>(&map_file));
    return done;
}

/// Gives back what nothing uses. Returns whether nothing is left. [mutex] must be held.
bool drop_regions() {
    regions.erase(std::remove_if(regions.begin(), regions.end(), [](const Region &region) {
        if (!region.uses.empty()) return false;
        munmap(region.base, region.length);
        return true;
    }), regions.end());
    has_model = !regions.empty();
    return regions.empty();
}

}  // namespace

bool ktr_map_model(const char *path) {
    const std::lock_guard<std::mutex> lock(mutex);
    if (!cover()) return false;
    const int file = open(path, O_RDONLY | O_CLOEXEC);
    if (file < 0) return false;
    struct stat status{};
    bool mapped = false;
    if (fstat(file, &status) == 0 && status.st_size > 0) {
        const bool same = has_model && status.st_dev == model_device && status.st_ino == model_file;
        mapped = same && std::any_of(regions.begin(), regions.end(), [](const Region &region) { return region.whole; });
        if (!mapped && (same || drop_regions())) {
            has_model = true;
            model_device = status.st_dev;
            model_file = status.st_ino;
            const auto length = static_cast<size_t>(status.st_size);
            // The same kind of mapping as LiteRT's own, so that a write would still not reach the file.
            void *base = map_any(length, PROT_READ | PROT_WRITE, MAP_PRIVATE, file, 0);
            if (base == MAP_FAILED) {
                os_log(OS_LOG_DEFAULT, "The model cannot be mapped as a whole: %{public}s", strerror(errno));
            } else {
                regions.insert(regions.begin(), Region{static_cast<uint8_t *>(base), round_to_pages(length), 0, true, {}});
                mapped = true;
            }
        }
    }
    close(file);
    return mapped;
}

void ktr_unmap_model(void) {
    const std::lock_guard<std::mutex> lock(mutex);
    drop_regions();
}

KTRMappingState ktr_mapping_state(void) {
    const std::lock_guard<std::mutex> lock(mutex);
    KTRMappingState state{};
    state.covered = cover();
    state.whole = std::any_of(regions.begin(), regions.end(), [](const Region &region) { return region.whole; });
    measure_addresses(state.limit, state.largest_free);
    state.failed_length = failed_length;
    state.failed_largest_free = failed_largest_free;
    return state;
}

void ktr_reset_mapping_failure(void) {
    const std::lock_guard<std::mutex> lock(mutex);
    failed_length = 0;
    failed_largest_free = 0;
}
