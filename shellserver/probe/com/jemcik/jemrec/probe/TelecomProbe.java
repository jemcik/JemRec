package com.jemcik.jemrec.probe;

import com.genymobile.scrcpy.FakeContext;
import com.genymobile.scrcpy.Workarounds;

import android.content.Context;
import android.media.AudioManager;
import android.os.Looper;
import android.os.SystemClock;
import android.os.UserHandle;
import android.telecom.PhoneAccount;
import android.telecom.PhoneAccountHandle;
import android.telecom.TelecomManager;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * What the recorder's question "is another app in a call of its own?"
 * (Platform.appCallOfItsOwn) gets from Telecom during a call, as the shell
 * asks it - for issue #159: a Samsung Wi-Fi call whose mode went 2 then 3
 * was kept off the mixer as "another app's call", with only the SIM call in
 * Telecom's list. NOT shipped.
 *
 *   CLASSPATH=/data/local/tmp/voip-probe.jar app_process / \
 *       com.jemcik.jemrec.probe.TelecomProbe <seconds>
 *
 * At the start: every Telecom account (package, user, self-managed or not).
 * Then every 250 ms the audio mode, isInCall, isInManagedCall and
 * isInSelfManagedCall for every account's package (true, false, or the
 * exception), and every second `dumpsys -T 2000 telecom`'s list of the calls
 * there are now ("mCalls:" - each call's state, marks and voip flag), as the
 * recorder reads it (Shell.dump). A line whenever any of it changes, stamped
 * with the milliseconds since the start. At the end: how long the dumps took,
 * and the setMode lines from `dumpsys audio` (who set which mode, when).
 * Runs of seven or more digits are masked: the dumps can hold numbers.
 */
public final class TelecomProbe {

    private TelecomProbe() {
    }

    public static void main(String[] args) throws Exception {
        int seconds = args.length > 0 ? Integer.parseInt(args[0]) : 60;
        // Before ANY mention of Workarounds - see VoipProbe.
        Looper.prepare();
        Field mainLooper = Looper.class.getDeclaredField("sMainLooper");
        mainLooper.setAccessible(true);
        mainLooper.set(null, Looper.myLooper());
        Workarounds.apply();
        Context context = FakeContext.get();
        TelecomManager telecom = (TelecomManager) context.getSystemService(Context.TELECOM_SERVICE);
        Field field = telecom.getClass().getDeclaredField("mContext");
        field.setAccessible(true);
        field.set(telecom, context);
        AudioManager audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);

        long start = SystemClock.elapsedRealtime();
        List<PhoneAccountHandle> accounts = accounts(telecom);
        System.out.println("t=0 wall=" + System.currentTimeMillis() + " accounts=" + accounts.size());
        for (PhoneAccountHandle handle : accounts) {
            System.out.println("  account " + handle.getComponentName().getPackageName() + " user="
                    + handle.getUserHandle() + " selfManaged=" + selfManaged(telecom, handle));
        }
        Method inSelfManaged = TelecomManager.class.getMethod("isInSelfManagedCall", String.class,
                UserHandle.class);

        String lastQuick = null;
        String lastCalls = null;
        long nextDump = 0;
        List<Long> dumpMs = new ArrayList<>();
        long end = start + seconds * 1000L;
        while (SystemClock.elapsedRealtime() < end) {
            long t = SystemClock.elapsedRealtime() - start;
            long modeAsked = SystemClock.elapsedRealtime();
            String mode = ask(audio::getMode);
            long modeMs = SystemClock.elapsedRealtime() - modeAsked;
            StringBuilder quick = new StringBuilder("mode=" + mode + (modeMs > 50 ? " (told in " + modeMs + " ms)" : "")
                    + " inCall=" + ask(telecom::isInCall) + " inManagedCall=" + ask(telecom::isInManagedCall)
                    + " selfManagedYes=[");
            for (PhoneAccountHandle handle : accounts) {
                String pkg = handle.getComponentName().getPackageName();
                String answer = ask(() -> inSelfManaged.invoke(telecom, pkg, handle.getUserHandle()));
                if (!answer.equals("false")) {
                    quick.append(' ').append(pkg).append('/').append(handle.getUserHandle()).append('=')
                            .append(answer);
                }
            }
            quick.append(" ]");
            String q = quick.toString().replaceAll("\\(told in \\d+ ms\\)", "(told late)");
            if (!q.equals(lastQuick)) {
                System.out.println("t=" + t + " " + quick);
                lastQuick = q;
            }
            if (t >= nextDump) {
                nextDump = t + 1000;
                // An app registers its account as its call begins (the
                // stand-in does, at its ring): the list asked again, as the
                // recorder asks it at every question.
                List<PhoneAccountHandle> now = accounts(telecom);
                for (PhoneAccountHandle handle : now) {
                    if (!accounts.contains(handle)) {
                        System.out.println("t=" + t + " new account " + handle.getComponentName().getPackageName()
                                + " user=" + handle.getUserHandle() + " selfManaged=" + selfManaged(telecom, handle));
                    }
                }
                accounts = now;
                long asked = SystemClock.elapsedRealtime();
                String dump = dump("telecom");
                long took = SystemClock.elapsedRealtime() - asked;
                dumpMs.add(took);
                String calls = calls(dump);
                if (!calls.equals(lastCalls)) {
                    System.out.println("t=" + t + " dump (" + took + " ms) mCalls:" + calls);
                    lastCalls = calls;
                }
            }
            SystemClock.sleep(250);
        }

        Collections.sort(dumpMs);
        if (!dumpMs.isEmpty()) {
            System.out.println("dumps: " + dumpMs.size() + ", ms min " + dumpMs.get(0) + " median "
                    + dumpMs.get(dumpMs.size() / 2) + " max " + dumpMs.get(dumpMs.size() - 1));
        }
        String audioDump = dump("audio");
        System.out.println("setMode lines from dumpsys audio:");
        if (audioDump != null) {
            for (String line : audioDump.split("\n")) {
                if (line.contains("setMode(") || line.contains("mode owner") || line.contains("Audio mode")) {
                    System.out.println("  " + mask(line.trim()));
                }
            }
        }
        System.out.println("done");
    }

    @SuppressWarnings("unchecked")
    private static List<PhoneAccountHandle> accounts(TelecomManager telecom) {
        try {
            Object all = TelecomManager.class.getMethod("getAllPhoneAccountHandles").invoke(telecom);
            return all == null ? new ArrayList<>() : new ArrayList<>((List<PhoneAccountHandle>) all);
        } catch (Throwable t) {
            System.out.println("getAllPhoneAccountHandles: " + why(t));
            return new ArrayList<>();
        }
    }

    private static String selfManaged(TelecomManager telecom, PhoneAccountHandle handle) {
        try {
            PhoneAccount account = telecom.getPhoneAccount(handle);
            return account == null ? "unknown(null)"
                    : String.valueOf(account.hasCapabilities(PhoneAccount.CAPABILITY_SELF_MANAGED));
        } catch (Throwable t) {
            return "unknown(" + why(t) + ")";
        }
    }

    /** The "[Call id=" lines under "mCalls:", as the recorder reads them
     *  (Checks.appCallInFront), one a line, numbers masked. */
    private static String calls(String dump) {
        if (dump == null) {
            return " (no dump)";
        }
        if (dump.contains("DUMP TIMEOUT")) {
            return " (dump timed out)";
        }
        String[] lines = dump.split("\n");
        for (int i = 0; i < lines.length; i++) {
            if (!lines[i].trim().equals("mCalls:")) {
                continue;
            }
            int depth = indent(lines[i]);
            StringBuilder out = new StringBuilder();
            for (int j = i + 1; j < lines.length && indent(lines[j]) > depth; j++) {
                String call = lines[j].trim();
                if (call.startsWith("[Call id=")) {
                    out.append("\n    ").append(mask(call));
                }
            }
            return out.length() == 0 ? " (none)" : out.toString();
        }
        return " (no mCalls: section)";
    }

    private static int indent(String line) {
        int n = 0;
        while (n < line.length() && line.charAt(n) == ' ') {
            n++;
        }
        return n;
    }

    private static String mask(String line) {
        return line.replaceAll("\\d{7,}", "***");
    }

    private static String dump(String service) {
        try {
            Process process = new ProcessBuilder("dumpsys", "-T", "2000", service).redirectErrorStream(true).start();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[64 * 1024];
            int n;
            try (InputStream in = process.getInputStream()) {
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
            }
            process.waitFor();
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            System.out.println("dumpsys " + service + ": " + why(t));
            return null;
        }
    }

    private interface Question {
        Object ask() throws Exception;
    }

    private static String ask(Question q) {
        try {
            return String.valueOf(q.ask());
        } catch (Throwable t) {
            return "error(" + why(t) + ")";
        }
    }

    private static String why(Throwable t) {
        Throwable cause = t instanceof InvocationTargetException && t.getCause() != null ? t.getCause() : t;
        return cause.getClass().getSimpleName() + ": " + cause.getMessage();
    }
}
