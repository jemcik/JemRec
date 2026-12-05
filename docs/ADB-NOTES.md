# Working notes on libadb-android

Five things about this library cost real time to find: the first four on the
target device, the fifth on the Android 16 emulator. None is documented
upstream, and four of them fail in ways that point at the wrong culprit. JemRec
builds the library from source since 1.14 (`libadb/`), with the fifth fixed
there; the rest are as upstream has them.

## 1. One stream per command kills the connection after exactly eight

The obvious way to run a command is `openStream("shell:<cmd>")`, read to EOF,
close. It works eight times.

```
 1..8   fine
 9      exec failed: Stream closed.
 10     exec failed: Stream closed.        ...and never recovers
```

Not a race, and retrying does not help. The cause is in `AdbStream.close()`:

```java
public void close() throws IOException {
    synchronized (this) {
        if (mIsClosed) return;     // <-- the whole problem
        notifyClose(false);
    }
    mAdbConnection.sendPacket(AdbProtocol.generateClose(mLocalId, mRemoteId));
}
```

`mIsClosed` is exactly what the connection thread sets when adbd's `CLSE`
arrives. For any stream the remote closed first - which is every one-shot
command, because the command finishes and adbd tears the stream down - `close()`
takes that early return and **the reciprocal CLSE is never sent**. adbd is left
holding half-open sockets and stops granting new ones once it has enough.

The fix is not to fix `close()`, which cannot send a packet it has already
decided not to send. It is to stop opening streams: keep ONE and reuse it.

## 2. `shell:` gets a PTY, and a PTY echoes

A persistent shell needs clean pipes. A bare `shell:` makes adbd allocate a
PTY, which echoes back everything written to it and prints a prompt:

```
HNBKQ:/ $ id
uid=2000(shell) gid=2000(shell) ...
```

The echoed command is indistinguishable from a line the command itself printed,
and a sentinel line arrives wearing a prompt so it never matches on equality.

`exec:sh` is the better service - `exec:` is the non-PTY one - and it fixes the
stream exhaustion. On this device it still produces an echo, so the reader also
drops the echoed lines explicitly. That is safe because the echo is exactly
deterministic: two lines are written per command, so two echoed lines come back,
each ending with the text written, in order.

**Do not try to fix this from inside the shell.** `stty -echo; PS1=''` seems
obvious and desynchronises the session instead: its own output is echoed under
the old settings while the reader is already looking for the new behaviour.

## 3. `connect()` returns false for success

Its Javadoc says so, quietly: false means "the connection attempt is
unsuccessful, **or it has already been made**".

```java
if (isConnected()) {
    return false;
}
```

Treating that boolean as success/failure reports a perfectly good connection as
broken. `isConnected()` is what actually settles it, so every call site checks
`ok || mgr.isConnected`.

## 4. A dead connection yields empty output, not an error

When the connection dies, the library's connection thread closes every stream
on it. A read begun after that returns end-of-stream (-1) rather than
throwing - `AdbInputStream` answers -1 for a closed stream before it looks -
so a command over it "succeeds" with no output, which for a recorder means a
file full of nothing and no error anywhere. (A read already waiting when the
stream closes throws "Stream closed." instead.) Checking `isConnected` before
each command turns that into a visible failure. A new stream is refused:
`AdbConnection.open` on a connection whose thread has ended throws
IllegalStateException, "connect() must be called first". The manager's
`openStream()` says "Not connected to ADB." only after a close of the app's
own: it asks the socket, which the library closes only then - 3.1.1's code.
This note used to say an open returned an empty stream.

## 5. An answer that comes before the wait is lost

`AdbConnection.open` sent its OPEN and then waited once on the new stream, with
no condition. adbd answers at once, so on loopback the connection thread could
handle the answer before the opener reached its wait: that notify woke nobody,
and the open waited until the connection was closed. On JemRec's one stream, an
`exec:sh` where nothing else comes, that was the whole of the proof's 10 s, and
it looked like a phone that did not answer. Upstream's open pull request #36
reports it on a Honor on Android 17. Fixed in JemRec's copy: the open waits
until the stream is answered, opened or closed (`libadb/PATCHES.md`).

---

## Not a library problem: quoting reaches two shells

Worth writing down because it wasted a diagnosis. This looks right and is not:

```bash
adb shell am broadcast ... --es cmd "echo hello"
```

The local shell consumes the quotes, the DEVICE shell then splits on the space,
and the app receives `cmd="echo"`. Commands with no spaces work, so `id`
succeeds and everything else silently returns empty - which reads exactly like
a library bug. Quote for both:

```bash
adb shell am broadcast ... --es cmd "'echo hello'"
```
