# State machines, runtime sequencing and USB protocol

This document describes transitions and execution order in current source. It is not a claim that hardware has been physically accepted.

## 1. Recording session lifecycle

Source: domain/model/SessionState.kt.

~~~mermaid
stateDiagram-v2
    [*] --> IDLE
    IDLE --> READY
    READY --> RECORDING
    RECORDING --> STOPPING
    RECORDING --> CRASH_CLOSED
    STOPPING --> COMPLETED
    COMPLETED --> [*]
    CRASH_CLOSED --> [*]
~~~

COMPLETED and CRASH_CLOSED are terminal. The service uses a session lifecycle mutex, serialized ingress mutex, process writer gate and bounded shutdown deadline. A stop request must prevent new writers, stop source jobs, wait for callbacks/jobs, drain pending rows, finalize diagnostics/metadata and close as COMPLETED only after finalization succeeds.

If the process dies while a session is open, startup recovery marks stale sessions as crash-closed after bounded recovery work. Recovery-only service commands must not accidentally start new observation collection.

## 2. Started-service command routing

ObservatoryServiceStartPolicy returns one of START_OBSERVING, RECOVER_ONLY, PASS_THROUGH or IGNORE.

An explicit recovery action, or a sticky null-intent restart with recovery pending, is routed to recovery-only unless a session/start is already active (then ignored). A pending recovery flag prevents an unrelated null-intent restart from falling through to ordinary collection. Explicit start enters collection. A null action starts only when continuity is enabled.

The service is a location foreground service. Android permissions and foreground-service restrictions apply; source code cannot override OS policy.

STOP remains available while the service is creating its persisted session. A stop request received in this interval is completed after startup reaches a stoppable state, or the service exits cleanly if session creation was not reached. A new START received during shutdown is deferred until successful finalization; a failed shutdown does not launch a replacement session or clear the pending-stop latch as if close had succeeded. Focused policy tests cover these decisions; a physical-device rapid start/stop/restart cycle remains unverified.

## 3. Observation ingress and persistence

~~~mermaid
sequenceDiagram
    participant OS as Android callback
    participant SRC as ObservationSource
    participant SVC as ObservatoryService
    participant GATE as Session writer gate
    participant Q as ObservationPersistenceQueue
    participant DB as Room
    participant BUS as LiveObservationBus
    OS->>SRC: measurement / status / sensor callback
    SRC->>SVC: RawObservation
    Note over SRC,SVC: Sensor source only: collect up to 16 rows or 50 ms; flush partial batch on source close
    SVC->>GATE: enter(sessionId)
    GATE-->>SVC: admitted
    SVC->>SVC: assign sequence + ingress monotonic timestamp
    SVC->>Q: enqueue(sessionId, stamped observation)
    Q->>DB: insert pending row
    Note over Q,DB: drain moves ordered batches up to 128 rows to observations transactionally
    SVC->>BUS: publish compact live signal
~~~

Source event time and Horizon ingress time are not interchangeable. The bus is for live refresh; Room is the durable record.

Sensor batching changes consumer scheduling and transaction amortization only. Android callbacks still use the existing bounded 64-item callbackFlow buffer and non-blocking send; a full or closed channel remains an explicit rejected callback. Each accepted observation is enqueued durably as an individual pending row before the collector proceeds, and is only then eligible for the ordered transactional batch drain. Batches do not decimate observations or change sequence/timestamp assignment. On source close, the collector drains the final partial batch before its flow job completes. A session is not finalized until source jobs have joined and the normal queue-empty and integrity barriers pass.

## 4. Analysis snapshot lifecycle

SessionAnalysisCoordinator sorts requested rows by sequence and observation identity, copies them into an immutable snapshot, records timestamp domains and event-time basis, and creates a version identity containing session/lifecycle, row count, sequence bounds, latest observation ID and row-identity SHA-256. It assigns a new generation to the requested channel, runs primary analysis and optional Fusion against the same snapshot, and refuses to publish a result when the generation is no longer current.

The live panel input is bounded to at most 512 newest rows per persisted observation type, so its aggregate may exceed 512. When the same session's refresh unexpectedly yields no rows, the last committed panel snapshot can be retained as a presentation safeguard; this is not a Room recovery path. Session changes do not reuse that snapshot.

This prevents a slow analysis of an older window from being displayed as the result for a newer request. It does not make the underlying observations more accurate.

## 5. USB host connection lifecycle

The current app supports a Silicon Labs CP210x USB-to-UART device only: VID 0x10C4, PID 0xEA60.

~~~mermaid
stateDiagram-v2
    [*] --> DISCONNECTED
    DISCONNECTED --> ENUMERATING: user requests Refresh
    ENUMERATING --> NO_DEVICE: no matching VID/PID
    ENUMERATING --> PERMISSION: matching device found
    PERMISSION --> DENIED: Android permission denied / timeout
    PERMISSION --> OPENING: permission granted
    OPENING --> CONNECTED: port open + 115200 8N1
    OPENING --> DISCONNECTED: open/configuration failure
    CONNECTED --> HANDSHAKE: controller sends HELLO
    HANDSHAKE --> READY: CAPABILITIES accepted
    READY --> READY: HEARTBEAT / PONG
    CONNECTED --> DISCONNECTED: detach / read or write failure / user disconnect
    READY --> DISCONNECTED: detach / read or write failure / user disconnect
    DENIED --> DISCONNECTED
    NO_DEVICE --> DISCONNECTED
~~~

Transport behavior:
- listDevices() filters exact VID/PID.
- connect() checks the device is still attached, requests temporary Android permission if needed, opens the CP210x port and configures 115200 baud, 8 data bits, no parity and one stop bit.
- Permission wait is bounded to 60 seconds.
- Reader uses 256-byte reads with a 250 ms timeout.
- Incoming chunks use a 64-entry channel with DROP_OLDEST; dropped chunks are counted. A dropped chunk can make a frame undecodable, so monitor the counter.
- Writes are serialized, bounded to one maximum encoded frame and use a 1,000 ms timeout.
- Controller resets decoder and sequence trackers on connect, sends HELLO, then accepts CAPABILITIES, HEARTBEAT and PONG frames.
- Disconnect closes the serial port, cancels and joins the reader, clears queued chunks and updates state.

### No automatic app launch on USB attach

The manifest declares android.hardware.usb.host as optional and exposes only the normal MAIN/LAUNCHER activity. It contains no USB_DEVICE_ATTACHED intent filter or device-filter metadata. Current source therefore does **not** auto-launch the app when the board is plugged into the phone. The user must open Horizon, request a device scan, grant Android USB permission and connect. Android USB permission is temporary and lasts only until that device is disconnected.

## 6. Wire frame and sequence state

A raw frame consists of:
1. version (u8);
2. message type (u8);
3. flags (u8);
4. sequence (u16 little-endian);
5. payload length (u16 little-endian);
6. device uptime timestamp in milliseconds (u32 little-endian);
7. payload (maximum 128 bytes);
8. CRC-16/CCITT-FALSE (u16 little-endian).

Raw bytes are COBS encoded. A zero byte terminates each encoded frame. CRC covers decoded header and payload, not the COBS envelope or delimiter.

Sequence tracking is 16-bit and wrap-aware. The first sequence is accepted. Later values are accepted only when unsigned delta is in 1..0x7FFF; duplicate (0) and stale/out-of-order (>=0x8000) values are rejected.

### Message behavior in current ESP32 firmware

| Message | Current behavior |
|---|---|
| HELLO | Reset board-side command sequence tracking and return CAPABILITIES |
| CAPABILITIES | 17-byte capability payload consumed by Android controller |
| HEARTBEAT | Periodic board health/uptime payload; current extended payload is 13 bytes |
| PING | Echo request payload in PONG |
| PONG | Android updates last-ping status |
| COMMAND | Explicitly rejected with ERROR |
| ACK | Type is defined; not evidence of a general command acknowledgement path |
| TELEMETRY | Type is defined; no general telemetry stream is promised |
| ERROR | Reports protocol/application rejection |

CAPABILITIES fields in order: protocol version u8, firmware major/minor/revision u8, CPU MHz u16 LE, flash bytes u32 LE, SoftAP enabled u8, IPv4 octets (4 bytes), max payload u8 and station count u8.

Current HEARTBEAT extended payload: uptime ms u32 LE, AP station count u8, free heap bytes u32 LE and minimum free heap bytes u32 LE. Android tolerates the legacy 5-byte form but only displays heap metrics for a valid 13-byte form.

## 7. ESP32 boot and Wi-Fi behavior

The ESP32 sketch starts UART at 115200 8-N-1 and emits a heartbeat every 5 seconds. It attempts SoftAP only when a local secrets.h supplies a valid HORIZON_WIFI_PASSWORD; Wi-Fi remains OFF without valid local credentials. The configured default SSID, Wi-Fi channel and station limit are in BoardConfig.h. The firmware does not expose generic peripheral commands in this milestone.

## 8. Failure handling

| Failure | Expected behavior |
|---|---|
| USB device not enumerated / wrong VID/PID | No supported device; no connection attempt |
| Permission denied or 60-second timeout | Connect fails closed |
| USB open/configure fails | Port is closed; state remains disconnected |
| Read/write failure | State changes to error/disconnected; operator reconnects |
| Incoming channel overflow | Oldest chunk dropped and counter increments |
| Bad COBS/CRC/version/length | Frame decoder rejects and counts invalid frames |
| Duplicate/stale sequence | Controller/firmware sequence tracker rejects frame |
| Missing CAPABILITIES | Board handshake is not established; do not infer capabilities |
| ESP32 COMMAND | Firmware returns ERROR; no peripheral action occurs |
| Missing orbit identity/catalog/backend | Prediction chain stops with explicit non-PREDICTED status |
| Missing GNSS clock/measurement evidence | Pseudorange path records abstention; it does not substitute zero |

## 9. Hardware acceptance checklist

For the exact phone, USB adapter, board and firmware build, record:
- device VID/PID and Android permission result;
- serial connection at 115200 8-N-1;
- HELLO/CAPABILITIES exchange and parsed firmware version;
- valid PING/PONG with echoed payload;
- at least three periodic HEARTBEAT records and monotonic uptime progression;
- RX/TX byte counts, valid/invalid frame counts and dropped-chunk count;
- unplug/replug and permission/reconnect behavior;
- board reset and app process restart behavior;
- whether any OS auto-launch behavior occurred (not implemented by current manifest);
- build hash and firmware SHA-256.

Successful compile or source-level protocol tests are not physical acceptance.

## Platform references

- [Android USB Host guide](https://developer.android.com/develop/connectivity/usb/host).
- [Room migration guide](https://developer.android.com/training/data-storage/room/migrating-db-versions).
