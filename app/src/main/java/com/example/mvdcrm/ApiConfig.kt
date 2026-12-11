
package com.example.mvdcrm
// подключение к серверу
object ApiConfig {
    // Для эмулятора Android  http://10.0.2.2:8000/
    // Для реального телефона в локальной сети — http://<IP_ПК>:8000/
    const val BASE_URL = "http://192.168.43.195:8000/"

    val HOME_ENDPOINT = "${BASE_URL}api/mobile/home"
    val SEARCH_ENDPOINT = "${BASE_URL}api/mobile/search"
    val LOGIN_ENDPOINT = "${BASE_URL}api/mobile/login"
    val DASHBOARD_ENDPOINT = "${BASE_URL}api/mobile/dashboard"
    val SUBMIT_VERDICT_ENDPOINT = "${BASE_URL}api/mobile/verdicts/submit"

    fun nextReportEndpoint(sectionId: Int): String =
        "${BASE_URL}api/mobile/sections/$sectionId/next-report"

    fun exitSectionEndpoint(sectionId: Int): String =
        "${BASE_URL}api/mobile/sections/$sectionId/exit"

    val ARCHIVE_SEARCH_ENDPOINT = "${BASE_URL}api/mobile/archive/search"
    val VERDICTS_META_ENDPOINT = "${BASE_URL}api/mobile/verdicts/meta"
    val MANUAL_VERDICT_ENDPOINT = "${BASE_URL}api/mobile/verdicts/manual"
}