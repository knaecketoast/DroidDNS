# Native Android components in DroidDNS 0.4.12-dev

> AI-generated DroidDNS documentation.

**Historical review.** The link maps below cover 0.4.12-dev (version code 21). The 0.4.13-dev development build changes the license page embedded in the engine. Compare new binaries against the [current inventory](../../engine/DEPENDENCIES.json) and repeat the checks below for changed executables.

**Findings for version code 21.** All six executables examined include Android startup code from the NDK. None of the six link maps shows a section pulled in from an NDK static archive. This includes `libclang_rt.builtins-*-android.a`, `libunwind.a`, `libc.a` and `libc++_static.a`. The [redistribution notices](NOTICES.txt) include the applicable copyright notices, conditions and disclaimers.

## Linked components

The [port helper](../../scripts/Build-BindHelper.ps1) and [engine](../../scripts/Build-Engine.ps1) are position-independent executables (PIE) with a `.so` extension. The review covered the Windows build using [Android NDK r30](https://developer.android.com/ndk/downloads) 30.0.16248370, API 26, LLVM 21.0.0 and Go 1.27.5. The SHA-256 hashes of all six comparison builds with link maps match the regular builds and the `sha256` and `bindSha256` fields in the [0.4.12-dev inventory](https://github.com/knaecketoast/DroidDNS/blob/v0.4.12-dev/engine/DEPENDENCIES.json).

| ABI | `libadguardhome.so` inputs beyond startup code | `libdgbind.so` inputs beyond startup code | NDK archive members across both maps |
|---|---|---|---|
| arm64-v8a | `go.o` and `000000.o` through `000021.o` | Object compiled from `bind53.c` | 0 |
| armeabi-v7a | `go.o` and `000000.o` through `000019.o` | Object compiled from `bind53.c` | 0 |
| x86_64 | `go.o` and `000000.o` through `000021.o` | Object compiled from `bind53.c` | 0 |

Every map lists `crtbegin_dynamic.o` and `crtend_android.o`. The startup object contributes `.text._start_main`, `.text.atexit`, `.text.pthread_atfork` and `.note.android.ident`. The end object’s `.text` section is empty. The `DT_NEEDED` entries for both executables list `libc.so` and `libdl.so`. The engine also lists `liblog.so`. Android provides these system libraries.

## Startup object provenance

The review used the [platform objects from the ndk-r30 tag](https://android.googlesource.com/platform/prebuilts/ndk/+/d3a4496257f6e19fe25dd960a8ceee1d848a31a8/platform/sysroot/usr/lib/) under the `26` subdirectory of each target triple, `aarch64-linux-android`, `arm-linux-androideabi` and `x86_64-linux-android`. The [sysroot NOTICE](https://android.googlesource.com/platform/prebuilts/ndk/+/d3a4496257f6e19fe25dd960a8ceee1d848a31a8/platform/sysroot/NOTICE) and all three end objects match the installed NDK byte for byte.

- **Startup objects.** Following [Google’s build procedure](https://android.googlesource.com/platform/ndk/+/c0a0a3e6712eeb645090766058cda091da0fdf70/ndk/crtobjectbuilder.py), the review removed the debug data and original Android note from each platform object. It then used `ld.lld -r` to add the [NDK identification note](https://android.googlesource.com/platform/ndk/+/c0a0a3e6712eeb645090766058cda091da0fdf70/sources/crt/crtbrand.S) compiled for API 26, r30 and build 16248370. All three results match the corresponding `crtbegin_dynamic.o` files in the NDK byte for byte.
- **Source identification.** The file checksums reported by `llvm-dwarfdump --debug-line` in the three original startup objects match the AOSP `android-17.0.0_r1` sources for [`crtbegin.c`, `__dso_handle.h`, `atexit.h` and `pthread_atfork.h`](https://android.googlesource.com/platform/bionic/+/06356e41c5ed7b12220b24c05ba4fdb873b126a7/libc/arch-common/bionic/) and [`libc_init_common.h`](https://android.googlesource.com/platform/bionic/+/06356e41c5ed7b12220b24c05ba4fdb873b126a7/libc/bionic/libc_init_common.h). The sixth file in the records is Clang’s `__stddef_size_t.h`. The DWARF checksums identify matching files but cannot establish a unique historical source revision.
- **End objects.** A separate rebuild of [crtend.S](https://android.googlesource.com/platform/bionic/+/06356e41c5ed7b12220b24c05ba4fdb873b126a7/libc/arch-common/bionic/crtend.S) and its assembly headers from the same AOSP tag also reproduced all three end objects byte for byte. The rebuild used the API 26 targets from the build scripts, `-gdwarf-4 -fPIC -c -Ibionic/libc`, the relative path `bionic/libc/arch-common/bionic/crtend.S` and, for arm64, `-mbranch-protection=standard`.
- **Inline code.** For all three helper builds, the C compiler’s `-M` dependency output lists the [Fortify headers](https://android.googlesource.com/platform/bionic/+/06356e41c5ed7b12220b24c05ba4fdb873b126a7/libc/include/bits/fortify/) for `fcntl`, `socket`, `stat`, `stdio`, `string`, `strings` and `unistd`. The SHA-256 hashes of all seven files match both the NDK platform files and the AOSP tag.

## License implications and repeat checks

[NOTICES.txt](NOTICES.txt) retains the BSD notices for Bionic and the Berkeley assembly headers from the NDK, including their conditions and disclaimers. The [Apache License 2.0](../Apache-2.0.txt) applies to `pthread_atfork.h`. The bundled [compiler-rt license text](https://github.com/llvm/llvm-project/blob/2d287f51eff2a5fbf84458a33f7fb2493cf67965/compiler-rt/LICENSE.TXT) provides the LLVM terms for reference. The [LLVM exception](https://llvm.org/LICENSE.txt) covers LLVM code embedded in object form during compilation. It leaves the Bionic terms unchanged.

To repeat the check, run the final Clang link for each ABI in a separate working copy with `-Wl,-Map=<file>`. This review supplied the Clang driver with a separate `CCC_OVERRIDE_OPTIONS` value for each link in the form `#+-Wl,-Map=<file>`. This kept the Go build information unchanged. Check the map for entries of the form `archive.a(object.o)` and direct object inputs. Run `llvm-readelf --dynamic` and compare all six SHA-256 hashes with the regular build outputs.

The maps describe the final link step. They do not break down previously compiled Go objects and provide only indirect evidence about inlined header code. The [Go and web inventory](../../engine/DEPENDENCIES.json) and the [Android runtime review](../android/README.md) cover additional components, including native AndroidX libraries, separately. Repeat the checks whenever binary hashes, toolchains, ABIs or link options change.
