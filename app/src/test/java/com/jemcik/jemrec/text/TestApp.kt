package com.jemcik.jemrec.text

import android.app.Application
import android.content.Context

/** What every Robolectric test runs under (robolectric.properties, which says
 *  why not JemRecApp): an Application with JemRec's text and nothing more. */
class TestApp : Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        Words.from(this)
    }
}
