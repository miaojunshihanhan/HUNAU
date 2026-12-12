package com.campusbox.hunau.app

import okhttp3.OkHttpClient

internal const val GLOBAL_DEFAULT_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 16; PLC110 Build/BP2A.250605.015; wv) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/149.0.7827.91 Mobile Safari/537.36 " +
            "(schild:00000000000000000000000000000000) (device:PLC110) Language/zh_CN " +
            "com.chaoxing.mobile/ChaoXingStudy_3_6.7.2_android_phone_10936_311 " +
            "(@Kalimdor)_00000000000000000000000000000000"

internal fun appHttpClientBuilder() = OkHttpClient.Builder().addInterceptor { chain ->
    chain.proceed(chain.request().newBuilder().header("User-Agent", GLOBAL_DEFAULT_USER_AGENT).build())
}
