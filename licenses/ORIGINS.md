# Provenance of selected third-party code

> AI-generated DroidDNS documentation. Original third-party license texts are reproduced below.

This document supplements the [Android notices](android/NOTICES.txt), [module licenses](../engine/THIRD_PARTY.txt) and [additional server notices](engine/ADDITIONAL-NOTICES.txt). It covers the input archives examined during the review. The build determines which classes and functions remain in a particular APK.

## Emoji2 and FlatBuffers

**The classes examined match FlatBuffers Java 1.12.0.** The [Emoji2 1.4.0 release](https://developer.android.com/jetpack/androidx/releases/emoji2#1.4.0) [relocates the classes](https://android.googlesource.com/platform/frameworks/support/+/2d25c5e925564cf1f52fb6d2f88088d2dd5becfe/emoji2/emoji2/build.gradle) to `androidx.emoji2.text.flatbuffer`. The [Noto module included in the build](https://android.googlesource.com/platform/frameworks/support/+/2d25c5e925564cf1f52fb6d2f88088d2dd5becfe/settings.gradle) [specifies version 1.12.0](https://android.googlesource.com/platform/external/noto-fonts/+/879db9c3eaed6ec1f72e96da10a865842047d142/emoji-compat-flatbuffers/build.gradle).

In the [Emoji2 AAR](https://dl.google.com/dl/android/maven2/androidx/emoji2/emoji2/1.4.0/emoji2-1.4.0.aar), `libs/repackaged.jar` contains all 45 classes from the [Maven JAR](https://repo.maven.apache.org/maven2/com/google/flatbuffers/flatbuffers-java/1.12.0/flatbuffers-java-1.12.0.jar). The comparison resolved constant pool references and normalized package names, the `ldc` and `ldc_w` instructions, and branch targets. Class headers, fields and all 448 method entries matched, including the JVM instructions where present. The four additional classes are [MetadataItem, MetadataList and their Vector classes](https://android.googlesource.com/platform/external/noto-fonts/+/879db9c3eaed6ec1f72e96da10a865842047d142/emoji-compat-flatbuffers/src/java/androidx/text/emoji/flatbuffer/). The comparison did not cover all debug or archive metadata.

| Archive | SHA-256 |
| --- | --- |
| Emoji2 1.4.0 AAR | `433febd3434a45667176c76a64f3f205ca6335a6b544c5b5d57f25a38a375242` |
| Embedded `libs/repackaged.jar` | `de10d78b35a33c1ade2607b63c29b3b70a856cad821b5bc711a9018eed9a43ab` |
| FlatBuffers Java 1.12.0 JAR | `3f8c088b4dd04a9858721f2e162508c94db0dd86f961e306ee63ef2eda871bf7` |
| [FlatBuffers Java 1.12.0 source JAR](https://repo.maven.apache.org/maven2/com/google/flatbuffers/flatbuffers-java/1.12.0/flatbuffers-java-1.12.0-sources.jar) | `6522155eaadf630f60c05154c4f79505f14675e408d10e0f40c7fbfebf0a21ab` |

Nineteen Java files and both Android metadata source files use [Apache-2.0](Apache-2.0.txt). They carry the following copyright notices.

```text
Copyright 2014 Google Inc. All rights reserved.
Copyright 2017 Google Inc. All rights reserved.
Copyright 2019 Google Inc. All rights reserved.
Copyright (C) 2017 The Android Open Source Project
```

**Additional license in the same archive.** [Utf8Safe.java](https://github.com/google/flatbuffers/blob/v1.12.0/java/com/google/flatbuffers/Utf8Safe.java) originated in Protocol Buffers. Its header in the source JAR contains the following BSD-3-Clause terms. Only the comment markers have been removed.

```text
Protocol Buffers - Google's data interchange format
Copyright 2008 Google Inc.  All rights reserved.
https://developers.google.com/protocol-buffers/

Redistribution and use in source and binary forms, with or without
modification, are permitted provided that the following conditions are
met:

    * Redistributions of source code must retain the above copyright
notice, this list of conditions and the following disclaimer.
    * Redistributions in binary form must reproduce the above
copyright notice, this list of conditions and the following disclaimer
in the documentation and/or other materials provided with the
distribution.
    * Neither the name of Google Inc. nor the names of its
contributors may be used to endorse or promote products derived from
this software without specific prior written permission.

THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS
"AS IS" AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT
LIMITED TO, THE IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR
A PARTICULAR PURPOSE ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT
OWNER OR CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL,
SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT
LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE,
DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY
THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT
(INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE
OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
```

## bbolt and etcd

[bbolt v1.5.0](https://github.com/etcd-io/bbolt/blob/v1.5.0/LICENSE) uses the MIT license. The [version of verify.go introduced on October 26, 2023](https://github.com/etcd-io/bbolt/commit/804c83609e40dce815f427601510ff6765f90880) matches the [file in the module used here](https://github.com/etcd-io/bbolt/blob/v1.5.0/internal/common/verify.go). From the import declarations onward, it matches [etcd revision c0aa3b6 from September 2023](https://github.com/etcd-io/etcd/blob/c0aa3b613ba1f76f6564cd3e28b7f3b99634b7c5/client/pkg/verify/verify.go) after replacing `ETCD_VERIFY` with `BBOLT_VERIFY`. The package name and file header also changed. The evidence establishes the file revision. The reference in the module does not identify a specific checkout of the entire etcd repository.

The [additional notices](engine/ADDITIONAL-NOTICES.txt) under `go.etcd.io/bbolt@v1.5.0` preserve the original `Copyright 2022 The etcd Authors` notice and the full file header. The applicable terms include [Apache-2.0](Apache-2.0.txt) for the incorporated code and the [bbolt MIT license](../engine/THIRD_PARTY.txt) with `Copyright (c) 2013 Ben Johnson`.

## Go-LZ4 and xxHash

[Go-LZ4 v4.1.33](https://github.com/pierrec/lz4/blob/v4.1.33/internal/xxh32/xxh32zero.go) identifies the code as a port of xxHash. A [2018 refactoring](https://github.com/pierrec/lz4/commit/7f4bd64aba4b03e434003ac9e586d71d444527f8) replaced the previously used Go library with internal files. A [2022 notice](https://github.com/pierrec/lz4/commit/edc95a188bc81afa4a34b114aafcb8d41513dc84) clarifies their origin. These references do not establish a specific C revision or demonstrate that the code was copied unchanged from the earlier Go package.

After normalizing whitespace, the BSD-2-Clause terms and disclaimer match across the [2014 revision](https://github.com/Cyan4973/xxHash/blob/f0f007f0424c12997a33d604c01664b30bb248f4/LICENSE), [v0.6.5 from April 2018](https://github.com/Cyan4973/xxHash/blob/v0.6.5/LICENSE), [v0.7.0](https://github.com/Cyan4973/xxHash/blob/v0.7.0/LICENSE) and [v0.8.3](https://github.com/Cyan4973/xxHash/blob/v0.8.3/LICENSE). The [additional notices](engine/ADDITIONAL-NOTICES.txt) contain the newer text. The [v0.6.5 header](https://github.com/Cyan4973/xxHash/blob/v0.6.5/xxhash.h) also states `Copyright (C) 2012-2016, Yann Collet.` The historical license text follows.

```text
xxHash Library
Copyright (c) 2012-2014, Yann Collet
All rights reserved.

Redistribution and use in source and binary forms, with or without modification,
are permitted provided that the following conditions are met:

* Redistributions of source code must retain the above copyright notice, this
  list of conditions and the following disclaimer.

* Redistributions in binary form must reproduce the above copyright notice, this
  list of conditions and the following disclaimer in the documentation and/or
  other materials provided with the distribution.

THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS" AND
ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED
WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE LIABLE FOR
ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES
(INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES;
LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON
ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT
(INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
```

[Go-LZ4](https://github.com/pierrec/lz4/blob/v4.1.33/LICENSE) uses BSD-3-Clause with `Copyright (c) 2015, Pierre Curto`. The [module licenses](../engine/THIRD_PARTY.txt) include the text. As a precaution, the notice from the [earlier Go library](https://github.com/pierrec/xxHash/blob/e555f5cda5a29fcc9bd2806d141115bdd2b1339f/LICENSE) is reproduced below. It differs only in the year.

```text
Copyright (c) 2014, Pierre Curto
All rights reserved.

Redistribution and use in source and binary forms, with or without
modification, are permitted provided that the following conditions are met:

* Redistributions of source code must retain the above copyright notice, this
  list of conditions and the following disclaimer.

* Redistributions in binary form must reproduce the above copyright notice,
  this list of conditions and the following disclaimer in the documentation
  and/or other materials provided with the distribution.

* Neither the name of xxHash nor the names of its
  contributors may be used to endorse or promote products derived from
  this software without specific prior written permission.

THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE LIABLE
FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL
DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR
SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER
CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY,
OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE
OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
```

## Distribution under GPL version 3

The terms identified here permit combining these components under [GPL version 3](../LICENSE). The Free Software Foundation classifies the [two-clause BSD license](https://www.gnu.org/licenses/license-list.html#FreeBSD), [three-clause BSD license](https://www.gnu.org/licenses/license-list.html#ModifiedBSD) and [MIT/Expat license](https://www.gnu.org/licenses/license-list.html#Expat) as GPL-compatible. The Apache Software Foundation confirms that [Apache-2.0 code may be included in GPLv3 projects](https://www.apache.org/licenses/GPL-compatibility.html). Each component’s terms still apply.

- For BSD-licensed code, retain the notices, conditions and disclaimers in source distributions. Include them in the accompanying materials when distributing binaries. BSD-3-Clause also restricts unauthorized use of the listed names for endorsement or promotion.
- For MIT-licensed code, include the copyright and permission notice. Under [Apache-2.0 section 4](https://www.apache.org/licenses/LICENSE-2.0#redistribution), include the license, mark modified files, preserve applicable notices in the source and make any relevant NOTICE attributions available.
- For the combined program, comply with the GPL, including the requirement to provide Corresponding Source under [section 6](https://www.gnu.org/licenses/gpl-3.0.html#section6). This documentation alone does not provide the source code.
