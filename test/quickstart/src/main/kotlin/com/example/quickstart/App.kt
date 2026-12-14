package com.example.quickstart

import android.app.Application
import dev.oathid.OathID
import dev.oathid.OathIDConfig
import dev.oathid.android.OathIDAndroid

class App : Application() {
    lateinit var oathid: OathID

    override fun onCreate() {
        super.onCreate()
        oathid = OathIDAndroid.create(
            this,
            OathIDConfig(issuer = "https://login.example.com", clientId = "cli_example"),
        )
    }
}
