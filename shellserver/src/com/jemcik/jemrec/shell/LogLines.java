package com.jemcik.jemrec.shell;

/**
 * Where a plain class's log lines go: the recorder's log on the phone
 * (Shell.LOG), a list in the tests. For the classes tested off the phone,
 * which cannot reach Ln - it is Android's Log underneath.
 */
interface LogLines {
    void info(String line);

    void warn(String line);
}
