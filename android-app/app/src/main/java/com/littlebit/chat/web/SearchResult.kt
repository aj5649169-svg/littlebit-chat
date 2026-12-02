package com.littlebit.chat.web

import java.net.URI

data class SearchResult(val url: String, val title: String, val excerpt: String) {
    companion object {
        fun https(raw: String): URI? = runCatching {
            URI(raw.trim()).takeIf {
                it.scheme.equals("https", ignoreCase = true) && !it.host.isNullOrBlank() && it.userInfo == null
            }
        }.getOrNull()
    }
}
