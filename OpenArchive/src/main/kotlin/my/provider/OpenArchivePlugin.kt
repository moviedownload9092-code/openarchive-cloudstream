package my.provider

import com.lagradost.cloudstream3.plugins.BasePlugin
import com.lagradost.cloudstream3.plugins.CloudstreamPlugin

/**
 * Plugin entry point.
 * CloudStream is class ko load karta hai aur load() ke andar
 * register kiye gaye providers ko app mein add karta hai.
 */
@CloudstreamPlugin
class OpenArchivePlugin : BasePlugin() {
    override fun load() {
        registerMainAPI(OpenArchiveProvider())
    }
}
