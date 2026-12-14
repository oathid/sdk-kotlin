package com.example.quickstart

import dev.oathid.AccessTokenInterceptor
import dev.oathid.OathID
import okhttp3.OkHttpClient
import okhttp3.Request

// Call an API of your company with the access token. The SDK refreshes the token.
fun apiClient(oathid: OathID): OkHttpClient =
    OkHttpClient.Builder().addInterceptor(AccessTokenInterceptor(oathid.session)).build()

fun ordersRequest(): Request = Request.Builder().url("https://api.example.com/orders").build()
