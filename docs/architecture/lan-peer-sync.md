# LAN peer sync (design and implementation checklist)

This draft begins the shared implementation for Android (phone and TV), Windows, macOS, Linux and iOS. The checked-in codec, Room adapter, invitation lifetime policy and exchange state machine are platform-neutral. It is not a user-visible sync feature yet. Do not merge before every platform has its device-pairing and sync paths.

## User flow

Settings → Sync → Nearby devices → Add device. Either peer can show an expiring QR code and a human-enterable six-digit code at the same time. The other peer can scan the QR or choose the nearby device and type the code. Show identities and require confirmation before granting access. Provide an address-entry fallback for networks that block discovery. No Google account or fixed listening device is required. Any two paired online peers can sync without a third device. Discovery/listening stops when the platform suspends the app; background execution is not promised.

On platforms without a camera, generating a QR works unchanged and typing the code is the alternative. Android TV should support the whole flow with a remote. The iOS scanner must request camera access only when used; code entry must work without it. For local discovery, use compatible DNS-SD/Bonjour service advertisements across all peers; advertise only an ephemeral discovery identity, protocol version and port, not data or secrets. Add scoped Android networking permissions and the iOS local-network usage and service declarations.

## Trust and transport

- Use a reviewed PAKE implementation with explicit key confirmation for the six-digit code and bind its transcript to both peer keys and to the protocol version. A visible code must not be sent in cleartext or used as a bearer credential. QR can carry a high-entropy one-time secret and authenticated identity data, but must require the same local confirmation. Do not implement custom cryptographic primitives.
- Limit both pairing attempts per session and concurrent handshakes, expire after five minutes, and consume the invitation on completion/cancellation. Store a per-device identity and pair authorization in secure storage. Forgetting a device revokes further exchange; it does not delete data imported earlier.
- Only authenticated, authorized sessions may reach the wire codec. Enforce length limits before allocating or buffering; apply timeouts and validate every batch. Local-only means no port forwarding or internet relay; validate reachability/interface, not just the user-entered address. Untrusted discovery metadata cannot grant access. Do not use any Google or extension credential for LAN authorization.
- Platform socket/discovery, QR/permissions, cryptographic dependency selection and interoperability tests are still release gates. RFC 9382 describes an explicit key-confirmation standard; Android ADB is a reference for binding PAKE to its TLS channel, not a wire protocol this app should copy blindly. The RustCrypto spake2 crate documents the absence of an independent audit, so it is not an automatic dependency choice.

## Data scope and Drive coexistence

- V1 data is history and playback/reading progress, including deletion markers, for online items recognizable on the receiving device. The wire envelope is distinct from Drive and WebDAV. It does not accept entire backups, settings, local paths, extension packages/accounts, cookies, downloads or OAuth credentials. Treat identity text as data; never open peer-supplied URLs or use them to auto-install sources. Export only stable canonical public URLs and skip URLs that are signed, credentialed, private or otherwise unsafe; batch and bound payloads. The current adapter requires a host-provided set of configured online sources and a unique existing row matching exact source and canonical public URL. Unknown/ambiguous rows are skipped and never trigger a lookup on the network. Before release, define how a paired device first learns about a work it has never opened, without allowing a peer to install extensions or to turn peer-supplied URLs into network requests.
- Reuse the local library merge semantics shared with Drive and its identity mapping. Incoming record IDs are not local database keys. Serialize local reconciliation in a transaction per batch shared with Drive's apply path; use row-level timestamps, preserve delete markers and preserve any newer edit made between download and apply. Never use the arrival time as a progress timestamp. Do not use largest episode/page as newest. Do not let imported batches overwrite unrelated content metadata. Deterministic tie-breaking, interrupted transfers, and retries must be covered.
- LAN has a separate opt-in and stays independent of Drive/WebDAV selection. If Drive is also enabled on a device, explicitly explain at setup that the normal Drive sync can upload progress received from other paired devices. LAN does not grant any peer Drive authority and does not change or trigger a new OAuth login. Existing devices can continue syncing while a peer is offline. Repeated exchanges of unchanged records must converge without dirtying rows.
- V1 should prefer automatic synchronization on foreground/connection, with a manual sync action for diagnosis and fallback.

## Release gates

- [x] Shared bounded wire format and reconciliation tests, with original progress timestamps, deletion markers and 64-bit IDs.
- [x] Shared one-time invitation policy: six-digit code plus 128-bit QR secret, expiration, one in-flight attempt and a shared attempt budget. JVM/Android use the OS SecureRandom; iOS uses Security.framework.
- [x] Shared consent exchange over an already authenticated bootstrap channel. The receiving device is not prompted if the other side rejects; trust can only be returned after both consent.
- [ ] Concrete authenticated pairing and persistent trust, with QR scanning/display, wrong-code handshake, and revocation tests. The invitation policy is not proof of peer identity.
- [x] Shared local import/export integrated with Room. LAN and the existing Drive paths use the same progress-write policy, including tombstones. The initial round-trip test uses local fixture databases, not a Drive account.
- [x] Bounded bidirectional exchange over an authenticated channel contract; incomplete transfers do not apply. Verified with an in-memory channel double, not a live socket.
- [x] After pairing, the JVM/Android adapter can exchange bounded frames over mutually authenticated TLS with a previously trusted certificate pin. Verified against two Room fixtures using real loopback TLS sockets.
- [ ] iOS TLS adapter, joining the authenticated bootstrap to trust storage, first-seen works, discovery and actual device integration.
- [ ] Android phone/TV, Windows/macOS/Linux and iOS device discovery, address fallback, controls and packaging.
- [ ] Real device round-trip: PC off, Android TV signed out, Android phone ↔ TV ↔ iOS, including first-pair denial and reconnect; bridge phone to Drive without regressions. Also verify desktop peers from each supported OS pair and exchange.

## Native pairing spike (Linux, not production)

The Linux loopback smoke test in `tools/lan-sync/verify-jpake.py` ran the upstream Mbed TLS 3.6.8 client/server programs in separate processes. Equal six-digit codes and equal dummy QR secrets completed J-PAKE and received an inner application response; a wrong code and an old captured connection were rejected before any application data. A TCP relay captured both directions and verified that neither test credential nor the HTTP exchange appeared as plaintext.

The tested Mbed TLS option is the TLS 1.2 `TLS-ECJPAKE-WITH-AES-128-CCM-8` suite. This is a feasibility result, **not** the production protocol choice: evaluate its private-use interoperability, short authentication tag and native packaging; investigate the PSA J-PAKE APIs and a modern authenticated transport before shipping. Neither this script nor any native dependency is in an application build. Do not use the upstream demo programs with real secrets.

Reproduction: unpack the verified upstream [Mbed TLS 3.6.8 release](https://github.com/Mbed-TLS/mbedtls/releases/tag/mbedtls-3.6.8) in an isolated directory, enable `MBEDTLS_ECJPAKE_C` and `MBEDTLS_KEY_EXCHANGE_ECJPAKE_ENABLED` with upstream `scripts/config.py`, and build the `ssl_client2` and `ssl_server2` targets. On Linux run `python3 tools/lan-sync/verify-jpake.py <mbedtls-build>/programs/ssl <scratch-output>`. It only binds loopback and uses dummy credentials.

The JVM/Android data transport uses TLS 1.3 where available, or TLS 1.2 with allowlisted ephemeral ECDHE/AEAD suites. Both peers must present the expected valid leaf certificate. Fingerprints come from authenticated pairing or protected storage, never from discovery. The adapter does not start a listener or create trust. A scoped literal/local address is still required at the host integration boundary; routable peer discovery and cancellation behavior need device tests. Wire frames are a 4-byte big-endian length followed by its payload; zero marks an authenticated completion. A peer closing the socket is not an end marker.

## Persisted consent checkpoint (JVM / Android)

Mutual approval issues a typed grant bound to the local certificate. The JVM-side store records only approved peer certificate fingerprints in an atomic, bounded file for that local certificate. A changed local identity starts with no grants. Invalid or oversized records fail closed, and an untrusted discovery candidate cannot create a grant. The Android boundary stores its P-256 signing key in Android Keystore and keeps the trust file in the app's no-backup directory. It is not yet invoked by any app screen or listener.

The connection factory checks the grant before and after TLS authentication. Forgetting a device blocks new TLS connections; the future session owner must also cancel any already established transfer when a user forgets a peer. A Linux real-socket test checked mutual TLS with saved grants reopened from disk and confirmed the next socket failed after a grant was removed. Android shared-library compilation passed; Android Keystore behavior on an emulator or physical device and the iOS identity/transport remain unverified.

## QR envelope and Android runtime checkpoint

A new invitation generates an independent 128-bit public discovery ID, stable until expiry or cancellation. For QR only, Kototoro's versioned text carries that ID and the independent 128-bit one-time secret. It is not a URL and has no port, device name, or other credential. The eventual scanner resolves the ID through service discovery (or a separately confirmed local address); the handshake still proves possession of the secret. The manual path keeps six ASCII digits as a string, including leading zeroes. The receiver rejects a mismatched invitation ID before consuming one of the active invitation's five attempts. Do not log QR text or advertise its private field.

The Android instrumentation fixture runs the production Keystore, trust-store and TLS classes over sockets on the Android runtime: two independent non-exportable test keys, saved grants reopened, and a blocked reconnect after revocation. Its approval channel is a test double, not PAKE. Run it with `./gradlew :core-library:connectedAndroidDeviceTest` on a test device. Managing peers through the app, camera integration, device-to-device discovery and iOS interoperability are still open.

## Android and JDK peer interoperability checkpoint

The Android TV API 36 emulator and a separate Windows JDK 17 process completed mutual TLS 1.3 and exchanged bounded frames and explicit end markers in both directions. This crosses Android Keystore/Conscrypt and JSSE. It uses an isolated ADB loopback forward with fresh, test-only certificate pins provisioned out of band and artificial data. It exercises Android's production data channel, but not the desktop app, DNS-SD or the production pairing handshake. It does not demonstrate iOS interoperability.

To repeat on a test emulator, build `./gradlew :core-library:assembleAndroidDeviceTest`, then on Windows run `tools/lan-sync/verify-android-jvm.ps1 -Serial emulator-5554 -Apk core-library/build/outputs/apk/androidTest/core-library-androidTest.apk` with an Android SDK and JDK 17+ in PATH. Use the actual test emulator's serial. The optional Android fixture is skipped in normal instrumentation without its test arguments. The runner removes only its own loopback forward and throwaway key files.

## iOS Network.framework interoperability spike

On an iOS 27 simulator, a Swift `NWListener` fixture using Network.framework/Security and a separate host JDK 24 process negotiated mutual TLS 1.3 and exchanged the same big-endian frames and zero terminators as the Android/JVM data channel. A wrong pin on either peer failed without completing a transfer. The same Swift source typechecked against the physical iOS ARM64 SDK. These are synthetic loopback checks with two temporary identities; the fixture is not linked into Kototoro, does not persist trust or implement pairing, and does not verify a physical device or discovery.

Reproduce on an Apple Silicon Mac with Xcode and JDK 17+ using `tools/lan-sync/verify-ios-jvm.sh <test-simulator-uuid>`. Select an already booted test simulator. The script creates two disposable PKCS#12 identities, imports the iOS identity in memory, and opens only a loopback socket. Use only the test keys.

## iOS App native transport checkpoint

The iOS app target now contains the same Network.framework transport tested by the iOS/JDK harness; the fixture no longer duplicates the implementation. It requires the expected certificate pin and an existing platform identity. Ordinary calls require an explicit Wi-Fi or wired Ethernet interface and numeric local address; the loopback constructor is available only in the test build. Direct IPv4 excludes public/mobile addresses, and IPv6 is restricted to link-local or unique-local addresses. It uses TLS 1.3, disables session resumption, checks certificate validity as well as the exact leaf pin, and bounds frame sizes and the time for each operation. Clean end is distinct from premature socket close.

The physical SDK typechecked the exact transport source. The iOS 27 simulator and Mac JDK passed seven loopback cases: round trip, wrong cert pin on either side, expired peer with its correct pin, an oversized frame, idle read timeout, and explicit cancellation. This did not build a full IPA or test real interface routing. Kototoro does not yet create the device identity, start the listener or route progress through this transport. Before exposing the feature, wire the Kotlin exchange, Secure Keychain-backed identity and grant lifecycle, PAKE and approved-device store, interface-scoped discovery and listener/session limits, UI and physical-device verification.

## iOS progress data path checkpoint

`IosLanPeerSync` owns one selected, preauthorized Swift TLS channel. Its Foundation data adapter invokes the shared Kotlin exchange against the app's `IosLibrary` and Room: only the caller's enabled online catalog, intersected with the registered and locally enabled sources, can be exported or imported. The current catalog and disabled flags are checked again before applying rows. A native callback failure is not an end frame; one complete, bounded transfer must arrive before the Room transaction. The channel is closed on exit or cancellation. This still does not start discovery, create or persist a device identity or grant, or expose LAN sync in the UI.

Validated with `./gradlew :ios-shared:iosSimulatorArm64Test --tests '*IosLanProgressSyncTest*' :ios-shared:linkDebugFrameworkIosSimulatorArm64`: two actual iOS Room tests covered outgoing data, importing under the receiver's local ID, ignoring a disabled source and not applying a valid batch before an interrupted end. Swift typechecked against that built Kotlin framework. A separate Mac JVM and an iOS simulator executable linked against the actual Swift and Kotlin app sources also completed a synthetic empty exchange through Room over mutual TLS. The split tests do not claim a two-device application/UI or real-device pairing run.

## Pairing session checkpoint

Both the six-digit and QR paths now feed the same cross-platform `LanPairingSession`: select the current invitation, use a PAKE that binds the protocol version, invitation ID and method, confirm both identities, and return only a typed approval. An unconfirmed or expired attempt cannot save a grant; a stale invitation does not consume the current invitation's attempts. The backend must own and abort its handshake transport on timeout or cancellation. The UI must cancel an in-flight session when its invitation is closed.

The native regression fixture links the upstream Mbed TLS J-PAKE demo suite; no production module links it. On Linux the exact shared Kotlin session drove separate native processes, proving both positive six-digit and QR cases issue matching grants, either wrong secret fails before a consent prompt, and local refusal produces no grants. Unit tests also cover shared retry limits and expiry during consent. The native C fixture built with the Android NDK for arm64-v8a and x86_64; two independent native processes inside the API 36 Android TV emulator exchanged synthetic identity/decision frames for both correct secrets and rejected each wrong secret. The Android run did not use JNI or an App screen, and it did not verify iOS PAKE. This does not promote the demo TLS 1.2 suite to production.

Reproduction on Linux: with the same verified, J-PAKE-enabled Mbed TLS 3.6.8 build used above, set `MBED_TLS_DIR` to that directory and build:
`cc -std=c99 -Wall -Wextra -Werror -I "$MBED_TLS_DIR/include" -I native-lan-pairing tools/lan-sync/jpake-consent-fixture.c native-lan-pairing/kototoro_lan_pake.c -L "$MBED_TLS_DIR/build/library" -lmbedtls -lmbedx509 -lmbedcrypto -o /tmp/jpake-consent-fixture`.
Set `KOTOTORO_LAN_JPAKE_FIXTURE=/tmp/jpake-consent-fixture` when running `./gradlew :core-domain:jvmTest --tests '*LanPairingSessionTest*'`; without it the real-native case is skipped. The optional `tools/lan-sync/smoke-jpake-consent.py` can also exercise a previously built fixture on Linux, or with `--adb <test-emulator-serial>` an exact fixture path already copied into `/data/local/tmp`. All test inputs are disposable.

## Native client adapter checkpoint

The experiment is now separated into a reusable C transport over caller-owned bounded socket I/O and a Kotlin/JNI adapter. The C side uses the verified upstream library, permits only the paired-identity frame and one decision in each direction, disables renegotiation and tickets in the bootstrap, and never exposes a TLS socket for reading progress. Java binds it to an already connected local socket; cancelling closes the underlying socket first and releases the native context serially after the native call returns. A library can be built on demand, but no production app artifact enables or ships it yet.

Two real JNI peers on Linux exercised correct six-digit and QR credentials, wrong-code rejection, and cancellation while the peer withheld its next handshake bytes. Android API 36 TV instrumentation ran the same Kotlin/JNI path with the x86_64 library in the test APK: both methods returned mutual grants and the wrong code returned none. NDK libraries for x86_64 and arm64-v8a compiled; the latter was not run. The iOS C/Swift/Room pairing bridge, desktop packaging, discovery, production protocol review and all app flows remain open. A test using a loopback socket is not a cross-device pairing test.

Build against a locally extracted, checksum-verified Mbed TLS 3.6.8 source tree with
`cmake -S native-lan-pairing -B <scratch> -DKOTOTORO_MBEDTLS_SOURCE_DIR=<verified-source> -DKOTOTORO_LAN_BUILD_JNI=ON`,
then `cmake --build <scratch>`. Point `KOTOTORO_LAN_JNI_FIXTURE` at the resulting native library when running `./gradlew :core-library:jvmTest --tests '*JvmLanNativePairingTest*'`. The isolated Android test requires the corresponding ABI library in the test APK's `jniLibs` and `-e lanNativeFixture true`; no test binary or upstream dependencies are checked in. Before introducing a release dependency, pin its distribution checksums and include the matching license/SBOM, supported ABIs, native hardening review and JNI keep rules.

## iOS native PAKE candidate

The exact common C bootstrap builds under the physical iOS and simulator SDKs from a fresh checksum-verified upstream archive. `tools/lan-sync/build-ios-pake.sh` produces a local arm64 device/simulator XCFramework with a Clang module and upstream license. No vendor artifact is committed or linked by default. The Swift app target contains an optional Network.framework binding, compiled only when this module is explicitly available. The binding restricts non-test connections to a selected Wi-Fi or wired interface and numeric local endpoints; it bounds each native operation and cancels the underlying TCP connection before cleanup.

The Swift binding typechecked for physical iOS and ran in the iOS 27 simulator against a separate host macOS C process. Both client/server directions accepted correct synthetic QR and six-digit secrets, exchanged the two bounded frame types, and rejected their wrong-secret counterparts. This does not create iOS device identities, save grants, or start discovery. The next integration is the iOS binding into the shared consent workflow and approved-device storage, then client packaging and physical-device tests. The experimental short-tag suite remains confined to bootstrap and is not enabled by default.

## iOS consent bridge

The optional iOS native pipe now drives the same shared Kotlin invitation and two-sided consent code as Android/JVM. It passes the code or QR secret directly to the native backend, shows only the authenticated peer identity to the consent callback, and returns a typed grant bound to the local certificate. The pipe closes even if the text is invalid, the handshake fails, or the user denies approval. The caller still owns the invitation presentation, the network listener and durable grant storage.

The actual iOS simulator framework and Swift/native adapter were linked together. The iOS simulator initiated against a separate macOS native process: six cases passed (grant, wrong secret and refusal, for both entry methods). Both sets of inputs were synthetic. Reproduce using `IosLanConsentFixture.swift` and `verify-ios-consent.py`: link the simulator KototoroShared framework and optional PAKE XCFramework together with `IosNativeLanPairing.swift` under the test-only loopback flag, then pass the test simulator UUID, Swift fixture and the Mac C fixture to the harness. This does not include the Keychain, DNS-SD, app UI or production build linkage.

## Discovery metadata and pairing preface

Advertisers use `_kototoro-pair._tcp` and exactly two TXT fields: version and anonymous invitation ID. No device name, pin, password, or grant appears in discovery. The selected peer's TCP connection then carries a fixed 21-byte preface: 3-byte magic `KLP`, version byte, method byte, and the raw 16-byte public invitation ID. It only selects the applicable one-time credential. The PAKE separately binds the protocol, method and invitation ID, so changing the unauthenticated preface cannot authenticate a peer. Unknown or stale values fail without prompting or taking the active invitation's attempt slot.

The JVM client/acceptor now writes or parses this preface before PAKE, with a total three-second read limit and no read-ahead into the handshake. 27 focused JVM tests passed on Mac, including the actual JNI handshake using that preface and stale-preface rejection; Android library compilation passed. iOS still needs to use this same preface at its endpoint boundary, and the app does not yet register or browse DNS-SD services.

## Matched iOS/JVM pairing preface

Both iOS roles now use the same exact 21-byte preface as the JVM code. The Swift side reads or writes it before entering the native library, with a three-second total bound. The receive path reads exactly the preface length and does not consume the start of the PAKE handshake. The Kotlin responder selects a current invitation from the preface rather than accepting a method or ID from UI/discovery as already verified.

The actual iOS Swift/Kotlin simulator build passed 14 cross-process cases against the separate Mac native fixture: grant, wrong secret and refusal for both credentials in each role; plus stale invitation rejection when iOS receives each method. DNS-SD registration/browsing, durable trust and user-facing entry remain separate.

## Scoped iOS Bonjour advertisement and browse

The optional iOS client can create a Network.framework advertiser and browser restricted to one chosen Wi-Fi or Ethernet interface. It advertises an anonymous ephemeral ID with only the two shared TXT fields. It rejects malformed, duplicate or ambiguous advertisements without making a connection. The app declares the Bonjour service and local-network purpose, but no discovery runs until a future UI starts the adapter. Resolving a selected service to a scoped numeric endpoint and Android/desktop browsing are still separate.

The linked simulator fixture validated the canonical TXT record and seven malformed encodings. In a separate live iOS 27 simulator smoke test, a scoped listener registered its synthetic Bonjour service and the scoped browser discovered it; the browser and listener were then stopped. This checks actual registration and discovery on the simulator network, not cross-device multicast, physical iPhone permission prompts, or a full pairing UI. `IosLanBonjourRecordFixture.swift` and `IosLanBonjourLiveFixture.swift` link against the simulator KototoroShared and optional PAKE build as the iOS consent fixture does.

## Android/TV scoped discovery checkpoint

Android API 34+ can register and browse the same anonymous DNS-SD invitation as
iOS on an explicitly selected Wi-Fi or Ethernet network. The listener is owned by
the caller and must be bound to a concrete address on that network; cancellation
or the discovery timeout removes registration/browsing. Resolving is an explicit,
bounded operation on only the selected instance. Android supplies decoded TXT,
rather than the raw record. Only the two application fields are consumed; PAKE
still has to authenticate the selected invitation and grant trust.

The numeric endpoint policy rejects DNS names, public, loopback, multicast,
broadcast, local-self and off-subnet destinations before opening a socket. Scoped
IPv6 link-local discovery must match the selected interface. The manual fallback
accepts a strict IPv4 literal plus public invite ID and port on all supported API
levels. The outbound socket revalidates the endpoint and is bound to the selected
Network before connecting. This adapter neither replaces app permission UX nor
turns on discovery by itself. Older Android devices use the manual path until
there is a safe scoped discovery alternative. The UI must deliver the public
selector (separately from the six-digit PAKE secret) for manual fallback.

The API 36 TV emulator instrumented the actual NsdManager registration/browse
and cancellation and verified that manual addresses reject DNS/public/self. The
manual positive fixture reached a separate host loopback TCP server through the
emulator's synthetic on-link 10.0.2.2 alias. These are component checks, not
Android/iOS cross-device multicast, PAKE over the resolved endpoint, or real TV
settings flows. Android local-network permission handling for current target SDK,
address changes and multiple advertised addresses remain acceptance items.

## iOS selected-service resolution and manual endpoint checkpoint

The scoped Bonjour browser returns an untrusted instance. Selecting it runs forced
multicast SRV/TXT and address queries on just the selected Wi-Fi or Ethernet
interface (a combined five-second timeout and cancellation). The TXT ID is
checked again before resolving only a local-domain hostname. No TCP connection
is opened to an unresolved service. The resulting numeric address and the
manual IPv4 fallback must match a directly connected private/link-local subnet;
the PAKE dial rechecks this before binding its socket. Public, multicast,
loopback, broadcast, unrelated subnets, self and mismatched IPv6 scopes are
rejected. DNS-SD selection is not authentication.

Run `tools/lan-sync/verify-ios-bonjour.sh <simulator-uuid> <shared-framework-parent> <PAKE-xcframework>`
with the optional candidate and the shared simulator framework built. An iOS 27
simulator published and found a real Bonjour service, resolved its numeric
address, rejected it as local self, and rejected a changed invitation ID.
Cancellation, manual endpoint construction/rejection without dialing, and
11 numeric policy checks passed. The existing 14 Mac/iOS PAKE cases exercised
the test-only loopback path. These checks do not prove peer connectivity on a
real LAN or permission UX. The Apple resolver is not wired to settings yet.

## iOS paired peer trust checkpoint

The iOS trust adapter accepts a typed, mutually approved PAKE grant only for the
certificate currently supplied to the adapter. It stores at most 32 canonical
peer fingerprints under that local fingerprint in a device-only, non-synchronizing
Keychain entry. No addresses, device names, invitation secrets, or Drive data are
stored. Rotating the local identity starts with no approved peers. Reopening the
adapter reads the backing store again; invalid or unavailable data fails closed.

Revoking a peer removes its saved pin and cancels its registered listeners and
channels, including during connection setup. A Keychain write failure is not
a successful revoke and must reach the UI. Connections are scoped and checked
against the selected interface before dialing/accepting; certificate validation
does not fetch over the network. Revocation does not roll back a Room transaction
already committed.

In the iOS simulator, the real Mac/iOS PAKE fixture created typed grants and
passed re-open, revoke, teardown callback, and corrupted record checks using
an injected test backing store. No-grant cases could not register sessions.
This did not verify actual Keychain access in the signed app or deletion during
an active physical connection. The adapter takes an externally supplied identity;
local long-lived key and certificate provisioning, Keychain rollout, and settings
remain before the feature can ship.

## iOS long-lived device identity checkpoint

The app can now provision a dedicated P-256 key and an application-only
self-signed leaf certificate. Key generation, CSPRNG and ECDSA signatures
use Security.framework. The narrow DER writer only encodes a fixed TLS
leaf profile (both client and server use, digital signature, not a CA).
The private key is held in the application's unlocked-device-only Keychain;
the certificate is saved separately. Loading reconstructs the same
SecIdentity and certificate pin. A missing key with an existing certificate,
invalid certificate, expired certificate, or inaccessible Keychain stops
setup instead of silently changing identity. The app still needs an explicit
reset/re-pair flow and UI for these failures. The app does not assume Secure
Enclave backing, and neither item is shared with Drive or other devices.

A separate SwiftUI simulator fixture (no Kototoro data) exercised real
Keychain storage over two app process launches. The second launch presented
the same pin, and a separate JDK 24 client pinned to the first launch's
certificate negotiated mutual TLS 1.3 and exchanged both frames. The general
iOS/JVM TLS fixture also passed all seven cases with freshly provisioned
Apple certificates, including mismatched/expired/malformed certificate checks.

To rerun the isolated app restart check, add LanPeerTls, IosLanPeerTrust,
IosLanDeviceIdentity and tools/lan-sync/IosLanIdentityAppFixture.swift to a
standalone SwiftUI simulator target with a bundle ID beginning with
`org.kototoro.lanidentityfixture`, the simulator KototoroShared framework,
and only in that fixture set `LAN_TLS_LOOPBACK_TEST`. Launch with `write`,
then relaunch with `read <fixture-client-certificate-pin>`. The resulting
Documents trust-probe-write/read files must have equal pins; use
trust-probe-port and the first pin for the JVM TLS fixture. No production
settings, physical Keychain behavior, pairing UI, or real LAN exchange was
verified in this test.

## iOS foreground pairing checkpoint

The experimental iOS foreground coordinator owns one nearby-device search,
one invitation, or one selected connection at a time. It opens an explicitly
selected Wi-Fi/Ethernet interface, awaits PAKE and mutual approval, and writes
the typed grant only if the visible flow is still current. Closing the view or
leaving the foreground cancels browsing, listener, pending connection and
consent. A fresh generation disqualifies late callbacks. Invite and browse
lifetimes are finite. Remembered fingerprints can be forgotten; pairing
itself sends no library data and does not touch Drive.

The app's experimental Settings row exists only when both
`LAN_SYNC_EXPERIMENTAL_UI` and the optional verified native module are
provided. It offers display of the one-time code/QR, nearby code or pasted QR
content, manual IPv4/code, explicit consent, and forgetting a device. The
camera scanner and the paired sync/reconnect view are not wired in this step.
The screen is not enabled by default, and the PAKE package still needs
production review.

The actual coordinator passed eight Mac/iOS simulator-loopback cases: approve,
decline, wrong secret and stop while awaiting consent, for both code and QR.
Approved cases checked persistence/forget through the trust adapter with an
injected store. Live service selection and peer exchange on physical Wi-Fi,
privacy permission recovery, end-to-end progress sync, and restart from the
settings UI remain later acceptance checks.

## Android foreground pairing host checkpoint

The JVM foreground session controls one hosting or outgoing attempt at a time.
It retains and closes any accepted socket even if a blocking factory completes
just after the coroutine is cancelled. The invitation expires with the shared
window, not per attempt. Only a typed mutual PAKE grant goes to the Android
Keystore-bound device trust adapter. Cancellation, invalid selectors or
credentials and refusal cannot produce a saved grant.

The Android host ties this to the selected Wi-Fi/Ethernet interface: concrete
private IPv4 listener (no wildcard), on-link checks before accepting peers,
scoped DNS-SD publish/selected resolve on API 34+, and manual numeric fallback.
It does not start automatically or load native code in an ordinary build. The
app still needs a module-safe UI entry, platform permissions, camera and
D-pad controls, a scoped paired-data host and release packaging.

A test-only native APK verified the JVM coordinator using Android Keystore
identities on x86_64 loopback. It covered code, QR, wrong code, refusal and
cancellation during confirmation; both synthetic sides reloaded their mutual
grants, and each forget removed its own grant. This is not a real Android-to-iOS
LAN test or a validation of the Android settings screen; the Android DNS-SD
runtime was checked separately above.

## Android and TV experimental settings

The normal Synchronization settings route can present a foreground pairing
dialog in a debug build with `-PkototoroLanPairingExperimental=true`. The
default is off, and the flag does not package or load the optional native
engine automatically. A missing engine is a visible error after the user
starts the flow. The app does not enable Drive or do any background LAN work.

The UI requests local-network access only from the explicit pairing dialog
on Android 17+. It enumerates eligible Wi-Fi/Ethernet networks on explicit
start and requires an unambiguous network during this experiment. The TV can
display a QR code and short code without a camera. Another device can enter a
nearby short code, paste QR text for a matching nearby invite, or use numeric
IPv4 and the short code when discovery is unavailable. The nearby label is
only an ephemeral invitation suffix; a QR match still requires the full
resolved ID and handshake. Both devices must explicitly approve.

The dialog is secure against ordinary screenshots, keeps credentials out of
saved-state bundles, and releases its operation and discovery on dismissal or
activity stop. The optional debug APK builds successfully; default generated
configuration has the flag off. Camera scanning, device management, paired
data, permission-denial/recovery on real API 37 devices, and a complete
D-pad-only TV / cross-OS smoke test are still required before release.

## Paired progress: foreground reconnect checkpoint

Android now has an internal one-shot listener/dialer for a previously paired
peer: an explicit numeric IPv4 address and ephemeral port on the selected
Wi-Fi/Ethernet link. It does not advertise a stable peer ID, resolve DNS,
listen in the background, or use a Drive account. Both sides require a stored
grant, and pinned mutual TLS is followed by a versioned readiness exchange
before either side exports history. The readiness batch is fixed and is
never passed to Room. An old or mismatched peer cannot advance to transfer.
The change is wire-incompatible with earlier internal prototype exchanges;
no production build uses them. Update both test endpoints together.

One grant store coordinates active JVM/Android transfers. Forgetting a peer
removes its grant and cancels/closes its active exchange; foreground
cancellation closes the socket too. A cancelled or incomplete incoming
transfer never reaches the atomic Room import. An import already committed
before cancellation is not rolled back. Enabled online sources are checked
against the initial scope again before both export and import.

This is transport and storage integration, not a user-visible reconnect
control. Persistent device selection UI, cross-device iOS↔Android/TV
testing, desktop integration, and Drive coexistence on real devices are
still required before enabling this feature.

## Android/TV paired-device settings

The same debug-only Synchronization settings surface now lists locally paired
devices, with a short on-screen certificate label to match between devices.
Labels are never advertised. A user chooses a stored peer, then either displays
a one-shot local address/port to that peer or types the address shown on the
other device. The full pinned identity, not the label or entered address,
authorizes the connection. Forgetting a device is separate from cancelling
a sync and requires confirmation. An unpaired list neither broadcasts nor
contacts another device.

The dialog requires the existing Local Network permission before network
operations (API 37+) and clears transient endpoints on dismissal/background.
The app supplies the shared Room database and rechecks the existing enabled
online-source list for export/import. No Drive credentials/settings are
accessed or changed by the LAN flow. Reconnect does not depend on the optional
native pairing library. This remains an experimental manual path; the iOS
and desktop reconnect UI, real-device pairing/discovery, and release
packaging still require acceptance.

## iOS paired-device settings

The independent `LAN_SYNC_EXPERIMENTAL_UI` setting now also exposes paired
devices without requiring the optional native PAKE module for reconnect.
The page reads only device-local grants, shares the same prefix label as
Android, and lets the user pick a peer and a Wi-Fi/Ethernet interface.
It shows an ephemeral IPv4 address/port for a one-shot listener or connects
to a manually entered on-link IPv4 address. The full pinned certificate and
the bilateral readiness exchange still authorize all transfer, not the
short label or address. Nothing is broadcast, and leaving the page,
backgrounding the app, or forgetting the peer cancels its open transport.
The iOS local-network dialog can appear while the scene is inactive;
the attempt is cancelled on background rather than on this temporary state.

The iOS app built for simulator with reconnect enabled, and an isolated
simulator app rendered the real setting with a fresh device Keychain. A
separate iOS Simulator ↔ JDK loopback fixture exercised the native pinned
TLS connection and the versioned readiness exchange into Kotlin/Room using
empty libraries. This is not a test of iOS ↔ Android on actual Wi-Fi; real
non-empty transfers, OS permission denial/recovery, camera, desktop and
production packaging remain required.

## Desktop foreground transport foundation

The JVM now has a desktop-only integration seam for the same code/QR
pairing and paired TLS/Room exchange. It accepts an already provisioned
local key store with one identity and an app-private grant directory.
It does not generate a key, persist a password, choose an adapter for the
user, or start a background listener. The desktop app is not wired to it yet.

The experimental manual path uses the selected interface's concrete private
IPv4 address and current prefix. It rejects DNS, public/off-link addresses,
broadcast and self. The outgoing TCP socket uses that local source address;
this does not claim a platform-level VPN route guarantee. The UI must label
and scope interfaces before release rather than assuming every enumerated
JVM adapter is a physical Wi-Fi/Ethernet adapter. No mDNS is added here.

On a Linux test host the actual listener bound only the selected private
IPv4 address, invalid destinations were rejected before dialing, and a
temporary EC test identity could not listen/dial for an unapproved peer.
The desktop runtime and Android compilation passed. Secure OS-specific
identity provisioning, device UI, discovery, and actual Windows/macOS/Linux
cross-device tests are still open.

## Desktop credential and settings integration

Desktop's Backup & Sync page exposes an opt-in LAN section when launched with
`-Dkototoro.lan.experimental=true`; it is not enabled by the packaged app by
default. The foreground dialog shows the local device label, allows manual
code or QR-text pairing against a chosen IPv4 link, displays QR/code for a
remote device, and supports manual progress sync and confirmed forgetting.
It uses the existing Room library, checks only enabled online sources, and
never signs into or changes Drive. Closing the dialog drops its session and
cancels owned work. For pairing, an audited optional native module must be
available to the JVM (`kototoro_lan_pairing`); reconnect itself does not use it.

Desktop's ECDSA/X.509 certificate is built with a pinned desktop-only
Bouncy Castle dependency. The encrypted PKCS#12 record and its random
password live together in a dedicated, per-profile OS credential item:
Windows Credential Manager, macOS Keychain, or Linux Secret Service. The
profile directory holds only a zero-length initialization lock and separate
public peer grants; there is no plaintext fallback or silent repair of a
corrupt credential. This is OS credential-store protection, not a claim that
the desktop TPM or Secure Enclave holds a nonexportable private key.

The Linux desktop app compiled using repository-pinned compatibility
artifacts, and JVM tests verified certificate use, persistence, corruption
and unavailable-store failure. A separate Windows fixture generated an
identity in an isolated Credential Manager item, reopened it in a second
JVM with the same fingerprint, and removed the fixture. This does not certify
macOS/Linux system keyrings, actual desktop-to-mobile LAN transfers, or
production native packaging.

## iOS camera checkpoint

The experimental iOS pairing screen opens a QR-only VisionKit camera sheet
on request. Only the existing versioned pairing envelope is accepted. A
recognized code fills the secure in-memory field; it is not a URL and never
connects by itself. Pairing still requires a matching nearby invitation,
a separate connection action, and consent on both devices. Closing the
scanner stops capture; leaving the pairing screen, switching interfaces,
expiring the invitation or backgrounding clears the pending QR. Permission
prompts alone do not cancel foreground discovery. Denial or unsupported
hardware leaves the six-digit path available.

The complete opt-in app built for iOS 27 Simulator with the optional native
module linked. The real camera sheet rendered its unavailable state and
six-digit fallback in an isolated simulator app. An iOS coordinator against
a separate Mac PAKE test process passed eight QR/code cases including
envelope validation, wrong secrets, refusal and cancellation. This does not
exercise a physical camera or its permission settings; those remain device
acceptance checks alongside Android capture and cross-platform LAN transfer.

## Android camera checkpoint

With the debug-only pairing opt-in, Android 14 and newer phones with a
camera can scan an invitation from the nearby-device form. CameraX and the
camera permission are present only in that opted-in debug variant. The
camera is not required for app installation or TV; TVs retain the display
and code paths. Older Android versions retain the numeric-address/code
path. Capture opens only on request and stops on cancellation, leaving the
dialog, or the first valid envelope. Camera access denial still permits
manual pairing. The QR-only decoder processes bounded luma planes locally
and never stores a frame. A validated QR populates the secure text field
rather than dialing; matching discovery, the existing full-ID check and
mutual consent still apply.

The enabled Android app compiled and an isolated x86_64 APK was assembled.
Three JVM tests used synthetic padded camera data to check valid QR,
non-pairing/wrong-version QR and input bounds. The default debug app compiled
with neither the camera permission nor the camera dependency. A Windows
API 35 emulator installed the isolated APK, but its host QEMU process
crashed before the settings UI became ready. Camera and camera-permission
end-to-end operation remain unverified. No production package was created.

## Checksum-verified ELF test packages

Use the official [Mbed TLS 4.1.2 release package](https://github.com/Mbed-TLS/mbedtls/releases/tag/mbedtls-4.1.2), not the repository snapshot. The builders share the digest recorded by that upstream release. They take an existing archive; they do not fetch or publish binaries. On a Linux build host with CMake, use a new output directory for each run:

    ANDROID_NDK_HOME=/path/to/ndk/28.2.13676358 \
      tools/lan-sync/build-elf-pake.sh android /path/to/mbedtls-4.1.2.tar.bz2 /tmp/lan-android
    JAVA_HOME=/path/to/jdk \
      tools/lan-sync/build-elf-pake.sh linux /path/to/mbedtls-4.1.2.tar.bz2 /tmp/lan-linux
    (cd /tmp/lan-android && sha256sum -c SHA256SUMS)

The Android package has the four configured ABIs, both Mbed TLS and TF-PSA-Crypto license notices and build metadata. The Android Gradle debug opt-in can consume it directly:

    ./gradlew :app:assembleDebug -PkototoroLanPairingExperimental=true \
      -PkototoroLanPairingNativeArtifact=/tmp/lan-android

The Gradle guard checks the expected inventory and individual checksums before admitting the opt-in debug artifact. Use a locally built artifact; the manifest is an integrity check, not a signature or an authorization for binaries from other sources. Neither the native library nor the experimental camera permission is injected into release builds even if the properties are present.

Two separate builds on the same Linux host (CMake 3.22.1, Android NDK r28c, GCC for host Linux) produced identical Android and Linux checksums. The four Android libraries identify as the intended architectures, and the 64-bit Android LOAD segments align to 16 KiB. Both ELF targets expose only the five JNI entry points. Three Linux tests used the newly built JNI library for code/QR pairing, wrong-code rejection and cancellation; none were skipped. The arm64 debug APK was assembled directly by Gradle, retained the native library and upstream license, and preserved 16 KiB ELF segment alignment. An invalid archive and corrupted artifact failed the integrity guards; a control release merge omitted the camera permission and local JNI and license files.

These are debug packages. Initial reproducibility was measured against the previous 3.6.8 baseline. Current dependency and regression results are in the migration checkpoint below. Platform signing, physical cameras and real multi-platform LAN acceptance remain separate.

### Windows x64 JNI test package

On Linux, point the Windows builder at a local x86-64 MinGW C compiler
and the include directory from a Windows JDK (including the win32
JNI header). The same verified upstream archive is required:

    WINDOWS_CC=/path/to/x86_64-w64-mingw32-gcc \
      WINDOWS_JNI_INCLUDE=/path/to/windows-jdk/include \
      tools/lan-sync/build-windows-pake.sh /path/to/mbedtls-4.1.2.tar.bz2 /tmp/lan-windows
    (cd /tmp/lan-windows && sha256sum -c SHA256SUMS)

For an isolated local test, copy the verified DLL to a dedicated directory
and provide that directory as the JVM library path. The file retains the
unprefixed name expected by the desktop JVM loader. The existing
JvmLanNativePairingTest can also load the absolute DLL path using
KOTOTORO_LAN_JNI_FIXTURE; set it only for the fixture invocation.

Two separate CMake/GCC 13 MinGW builds matched byte-for-byte. The PE x64
DLL exports the five JNI methods and does not import additional MinGW
runtime DLLs. A separate Windows x64 JDK 25 process loaded it by library
name, and the real Kotlin JNI suite passed all three tests on Windows:
code and QR pairing with wrong-code rejection, cancellation while reading,
and stale invitation rejection. These were local loopback tests and do
not verify a Windows installer, ARM64 desktop, or physical LAN transfer.

## Mbed TLS 4.1 LTS migration checkpoint

The experimental bootstrap now builds from the checksum-pinned Mbed TLS
4.1.2 release and its bundled TF-PSA-Crypto. The shared PSA backend is
initialized once through pthreads before use; concurrent socket workers
use PSA's threaded configuration and no persistent key storage. Session
tickets, caching and renegotiation are disabled in this build. The invitation
format, pinned TLS 1.2 J-PAKE suite, framed consent and separate pinned
TLS 1.3 progress transport did not change. Upstream still labels its
J-PAKE TLS suite experimental: moving to a maintained dependency is not
a protocol security review or a production opt-in.

Verified with newly built libraries:
- Fresh and mixed 3.6.8/4.1.2 Linux loopback peers, in both mixed roles:
  correct code/QR exchanged consent frames and incorrect credentials failed.
- Three Kotlin JNI tests each on Linux, Windows x64 and macOS arm64, with
  no skips. Android four-ABI build, preserved 16 KiB 64-bit ELF alignment,
  and an arm64 debug APK containing the JNI library and both notices.
- iOS device/simulator XCFramework and the complete iOS Simulator app
  compiled. The actual iOS coordinator passed eight code/QR cases against
  an old macOS peer and again against an updated one (approve, reject,
  wrong value, cancel). No physical camera or cross-device progress
  exchange was exercised.
- Android, Windows and Linux 4.1.2 binaries matched byte-for-byte across
  separate builds on the same toolchain. This does not certify signing,
  distribution, or actual Wi-Fi/Drive behavior.

## Non-empty iOS Simulator and JVM Room exchange

With a prepared Gradle cache, a built shared simulator framework and a
booted test simulator, run:

    tools/lan-sync/verify-ios-jvm-room.sh <test-simulator-uuid> \
      ios-shared/build/bin/iosSimulatorArm64/debugFramework

The fixture creates two throwaway databases and fresh, mutually pinned
test identities. It uses the actual Swift Network.framework transport,
the iOS Kotlin bridge and the desktop JVM Kotlin transport and Room
adapters. The two databases intentionally use different work IDs for the
same source and public URL. Neither process reads the user's library nor
contacts Drive.

The original sync updated two records on each side. It preserved a newer
intentional rewind over an older higher chapter, propagated a tombstone
without reviving the row, imported each side's new progress with its
original timestamp under local IDs, and ignored an unmatched work. A
second exchange after reopening both databases applied zero updates.
This is a localhost test, not evidence of physical network permission,
discovery, QR camera behavior, final packages or Drive coexistence.

## Linux desktop identity restart check

Use a built `desktop-app.jar`, JDK 17 or newer, and the runtime JARs for
Kotlin stdlib, JNA, and Bouncy Castle (provider, PKIX and util). With the
`dbus-run-session`, `gnome-keyring-daemon` and `secret-tool` commands
available, run:

    tools/lan-sync/verify-linux-desktop-keyring.sh '<absolute desktop and dependency classpath>'

The fixture launches three JVMs against separate D-Bus sessions and Secret
Service processes within the same throwaway home: create a LAN identity,
reopen it and compare the certificate fingerprint, then clear that slot.
It checks that the temporary app profile contains only an empty lock file.
No normal login keyring, app profile, Drive credential, or network is used.
This verifies the Linux credential backend across process restarts, not a
desktop installer, discovery, or transfer to a separate machine.

## Android phone and TV field-test checklist (experimental build)

Use disposable app profiles, book chapters and devices on a trusted private
network. Do not restore a production backup into a debug test profile or sign
in to a regular Drive account. Check the APK app ID, signing certificate and
ABI before installation; an isolated test profile must also have unique
content-provider authorities and Android account type. The experimental
debug build is not a production update.

1. Put the Android phone and TV on the same LAN and turn off the computer.
   With Drive signed out on both devices, open Backup & Sync on each device.
   On TV, show a code/QR. Scan from the phone and confirm both prompts. Forget
   the device, generate a new invitation and repeat with the six-digit code.
2. Prepare the same two test works on both devices. Read one work farther on
   the TV and the other on the phone. On the TV, open Paired devices and show
   its sync address. On the phone, choose the TV and enter the shown address
   and port. Confirm that both results and both history screens show the
   other device's progress. This is a manual sync, not a background service.
3. With the devices temporarily disconnected, re-read an earlier chapter on
   the device with the newest reading event. Reconnect; its newer reading
   time must win. Delete a test history item on one device; it must not
   resurrect after repeat sync. Forget the peer; further sync needs pairing.
4. On Android 17, repeat after denying local-network access, then grant it
   from the indicated settings and retry. Denying camera access on the
   phone must still allow using the pairing code.
5. Verify Drive separately on a dedicated test Google account and a build
   recognized by Google authorization for its app ID/signing certificate.
   TV remains signed out. Enable Drive on the phone, repeat LAN sync, and
   confirm both paths still converge without reverting progress. A debug
   package rejected by Google is not a result for Drive coexistence.

Record the tested app SHA/ABI, Android versions and pass/fail for each route.
Do not include pairing codes, tokens, IP addresses or personal history in
public reports. iPhone permission/camera and signed packages have separate
acceptance checks.

## Desktop nearby pairing

The experimental desktop dialog can publish and find the same
`_kototoro-pair._tcp` invitations as Android and iOS, using JmDNS 3.6.5
on the explicitly selected multicast-capable IPv4 interface. Publishing
stops with the invitation. Only the ephemeral selector, protocol version
and port are announced; the mDNS host label is random instead of the
computer name. A scan runs only after a tap and closes after its short
window. No progress or trusted-peer presence is advertised.

Selecting a matching entry fills the address, port and invitation ID for
six-digit entry. It never dials on discovery or bypasses the usual PAKE
and mutual consent. The app checks the direct subnet again when dialing;
ambiguous, malformed, non-local and self records do not become candidates.
Manual address/code and QR-text routes remain available if multicast is
blocked. Sync after pairing remains manual in this checkpoint.

Linux desktop settings, record validation (including real library TXT
encoding), and existing local-link unit tests passed. A dedicated JVM
fixture used the actual desktop adapter on two physical computers on
the same Wi-Fi. macOS arm64/JDK 24 and Windows x64/JDK 25 both discovered
and resolved the other side's temporary invitation after switching to
JmDNS 3.6.5. The previous 3.6.4 runs did not find the peer. This is
two-host discovery only, not a check of PAKE, history, Drive, desktop
installers, or mobile interoperation.

## Physical desktop pairing and non-empty Room exchange

The local `:core-library:stageDesktopLanRoomFixture` task stages an optional
JVM fixture, never an application or identity. On two computers on a trusted
test LAN, make separate private `kototoro-desktop-room-fixture-*` directories.
Put a locally built PAKE library (under its JDK platform filename) and a new
EC PKCS#12 `identity.p12` with the fixture-only password `testfixture` in each.
Use only test identities; do not point the fixture at a Kototoro data directory.
Use the staged `main`, `test`, and `lib/*` as the Java classpath and invoke
`org.skepsun.kototoro.core.library.DesktopLanRoomFixture`:
- Listener: `<fixture-dir> <local-IPv4> listen seed`. Give its synthetic
  `pair-reference` to the dialer out of band, never in a shared log.
- Dialer: `<fixture-dir> <local-IPv4> dial seed <path-to-pair-reference>`.
  When the listener writes its `sync-reference`, copy it atomically to
  the dialer's fixture directory. Only these manual connection details
  are copied; the encrypted sockets transfer the progress.
- Restart both JVMs and repeat with `listen replay` / `dial replay`, with
  no pair reference. Remove or move the old sync-reference files before
  obtaining a new listener address. The existing isolated grants and
  databases are kept for this step.

On macOS arm64 and Windows x64 connected directly over Wi-Fi, the actual
desktop session completed mutual short-code pairing via Mbed TLS 4.1.2.
Verified pinned TLS 1.3 progress exchange between separate synthetic Room
databases, with two updates each, newer intentional rewind, propagated
tombstone and native local work IDs. After restarting both peer processes,
the same history converged with zero changes and no re-pairing. This
does not verify desktop installer UI, physical mobile devices, QR capture,
or real Google Drive coexistence.

## iOS Simulator and Windows over real Wi-Fi

The non-empty Room fixture also supports an explicit on-link IPv4 run.
Use the same synthetic records and disposable certificates as the
loopback fixture. Pass the selected Wi-Fi/Ethernet interface name after
the expected update count to the Swift listener. On the JVM peer, append
its own interface IPv4 address and the listener's IPv4 address to the
usual five fixture arguments. The JVM still uses the desktop link policy,
and Swift uses the normal scoped listener initializer rather than the
loopback exception. Leave the extra arguments absent for the unchanged
loopback regression script.

The tested iOS 27 Simulator and a separate physical Windows x64 host
exchanged the known records over the actual Wi-Fi link with mutually
pinned TLS 1.3. Both applied two updates, with intact original timestamps,
rewind and deletion. iOS ignored the deliberately unmatched work; neither
side wrote a second time after both databases reopened. The certificates
were provisioned for this fixture, not negotiated through pairing. This
does not test an iPhone's local network permission, its camera, a TV,
or a live Drive account.

## Mobile distribution opt-in

The official Android Release and Nightly APK workflows and the official iOS
unsigned IPA workflow now explicitly prepare the pairing component from the
same checksum-pinned source. Bundled builds expose the settings entry;
opening settings does not start a listener, request a camera, or upload data.
Pairing remains an explicit action with two-sided confirmation; sync remains
foreground, manual, progress-only, and separate from Drive. The UI remains
labelled experimental during field verification.

- Android: the official flag requires the complete Android artifact with
  verified per-file SHA-256. The Release and Nightly manifest use a
  camera-only overlay (no debug probe, no required camera on TV). The
  paired build carries both upstream licenses and keeps JNI method names
  through minification. Android builds without the artifact/flag and
  benchmark builds do not expose the LAN entry.
- iOS: the archive step accepts the static iOS device slice, not the
  simulator slice. The explicit rollout condition requires the Clang
  module at compile time, and the IPA carries both licenses. Ordinary
  local builds with no package option remain unchanged.
- Desktop distribution is independent; these mobile workflow changes
  do not add the native component to Windows, macOS or Linux installers.
  No release is published by merging this code alone.

Physical mobile pairing, Android 17 and iPhone permission recovery,
independent review of the pairing protocol, and real-account Drive
coexistence are separate from build acceptance.

### Foreground reconnect discovery (Android 14+ and desktop)

Select a directly paired device on each side. **Wait for sync** advertises a private-interface
listener for up to 90 seconds; **Find and sync** looks up the current IPv4 port for the selected
pair. Use the displayed address and port for older versions, older Android, or when multicast
is unavailable. Do not change or copy trust grants when introducing a third device.

Discovery uses a separate `_kototoro-sync._tcp` service. TXT fields are `v=1` and `id=<nonce><tag>`;
instance name is `Kototoro-` plus the first 12 hex digits of the ID. The nonce is 8 fresh random
bytes in lowercase hex. The tag is the first 8 bytes (lowercase hex) of SHA-256 over UTF-8
`Kototoro:sync:1:<listenerPin>:<clientPin>:<nonce>:<bucket>`. Pins are full lowercase leaf
certificate SHA-256 hex; the bucket is floor(Unix seconds / 120), in decimal. Accept the current
or an adjacent bucket. See LanNearbySyncTest for a fixed interoperability vector.

These are **public routing hints**, not secrets or proof of trust. Anyone knowing both public
certificates can reproduce or identify a hint. Only an unambiguous match on the selected link
may lead to a connection. The manual and discovered paths must both authenticate the exact
selected, still-approved pair with mutual pinned TLS before transferring any library data.

Only the instance name and TXT payload are controlled by the application on Android/iOS.
The OS may expose its local hostname as the SRV target, and IP addresses are visible on the
link. Desktop JmDNS uses a random hostname and instance name. Unauthenticated connections
do not consume the Android/desktop waiting session; the original 90-second deadline still
applies. Once an authenticated transfer starts, a failure is terminal and never replayed.
