package com.kapamilya.serena.browser

import android.net.http.SslError
import android.webkit.WebViewClient

/** Shown by the app in place of a page. Never made of web content, so no page can imitate its buttons for us. */
class Notice(val kind: Kind, val url: String, val detail: String = "") {
    enum class Kind(val title: Int, val text: Int) {
        OFFLINE(R.string.n_offline, R.string.n_offline_text),
        NOT_FOUND(R.string.n_not_found, R.string.n_not_found_text),
        NO_ANSWER(R.string.n_no_answer, R.string.n_no_answer_text),
        LOOP(R.string.n_loop, R.string.n_loop_text),
        OTHER(R.string.n_other, R.string.n_other_text),
        PLAIN_ONLY(R.string.n_plain, R.string.n_plain_text),
        CERT_DATE(R.string.n_cert, R.string.n_cert_date),
        CERT_NAME(R.string.n_cert, R.string.n_cert_name),
        CERT_UNKNOWN(R.string.n_cert, R.string.n_cert_unknown),
        DANGER_TRICK(R.string.n_danger, R.string.n_danger_trick),
        DANGER_SOFTWARE(R.string.n_danger, R.string.n_danger_software),
        DANGER_OTHER(R.string.n_danger, R.string.n_danger_other),
        NAME_FORGED(R.string.n_name, R.string.n_name_forged),
        NAME_BORROWED(R.string.n_name, R.string.n_name_borrowed),
        CRASHED(R.string.n_crashed, R.string.n_crashed_text),
        NO_ENGINE(R.string.n_no_engine, R.string.n_no_engine_text)
    }

    val canRetry get() = kind in setOf(Kind.OFFLINE, Kind.NOT_FOUND, Kind.NO_ANSWER, Kind.LOOP, Kind.OTHER, Kind.PLAIN_ONLY, Kind.CERT_DATE, Kind.CRASHED)
    /** Only a doubtful name and a missing encryption are the person's to decide. A wrong certificate is a closed door. */
    val canGoOn get() = kind == Kind.PLAIN_ONLY || kind == Kind.NAME_FORGED || kind == Kind.NAME_BORROWED

    companion object {
        fun cert(error: SslError): Kind = when {
            error.hasError(SslError.SSL_UNTRUSTED) -> Kind.CERT_UNKNOWN
            error.hasError(SslError.SSL_IDMISMATCH) -> Kind.CERT_NAME
            error.hasError(SslError.SSL_EXPIRED) || error.hasError(SslError.SSL_NOTYETVALID) || error.hasError(SslError.SSL_DATE_INVALID) -> Kind.CERT_DATE
            else -> Kind.CERT_UNKNOWN
        }
        fun load(code: Int, online: Boolean): Kind = when (code) {
            WebViewClient.ERROR_HOST_LOOKUP -> if (online) Kind.NOT_FOUND else Kind.OFFLINE
            WebViewClient.ERROR_CONNECT, WebViewClient.ERROR_TIMEOUT, WebViewClient.ERROR_IO -> if (online) Kind.NO_ANSWER else Kind.OFFLINE
            WebViewClient.ERROR_FAILED_SSL_HANDSHAKE -> Kind.NO_ANSWER
            WebViewClient.ERROR_REDIRECT_LOOP -> Kind.LOOP
            else -> if (online) Kind.OTHER else Kind.OFFLINE
        }
        fun threat(type: Int): Kind = when (type) {
            WebViewClient.SAFE_BROWSING_THREAT_PHISHING -> Kind.DANGER_TRICK
            WebViewClient.SAFE_BROWSING_THREAT_MALWARE, WebViewClient.SAFE_BROWSING_THREAT_UNWANTED_SOFTWARE -> Kind.DANGER_SOFTWARE
            else -> Kind.DANGER_OTHER
        }
    }
}
