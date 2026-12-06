package org.skepsun.kototoro.core.network.webview.adblock

import androidx.annotation.CheckResult
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Very simple implementation of adblock list parser
 * Not all features are supported
 */
class RulesList {

    private val blockRules = RuleIndex()
    private val allowRules = RuleIndex()

    operator fun get(url: HttpUrl, baseUrl: HttpUrl?): Rule? {
        val context = RequestMatchContext(url, baseUrl)
        val rule = blockRules.findMatch(context) ?: return null
        return rule.takeIf { allowRules.findMatch(context) == null }
    }

    fun add(line: String) {
        val trimmed = line.lowercase().trim()
        if (trimmed.isEmpty() || trimmed.startsWith('!') || trimmed.startsWith('[')) {
            return
        }
        // Cosmetic / element-hiding / scriptlet rules never match network URLs and bloat list scans.
        if (trimmed.contains("##") || trimmed.contains("#@#") || trimmed.contains("#?#") || trimmed.contains("#$#")) {
            return
        }
        val parts = trimmed.split('$', limit = 2)
        val pattern = parts.first().trim()
        if (pattern.isEmpty()) {
            return
        }
        pattern.addImpl(isWhitelist = false, modifiers = parts.getOrNull(1)?.takeIf { it.isNotBlank() })
    }

    fun trimToSize() {
        blockRules.trimToSize()
        allowRules.trimToSize()
    }

    private fun String.addImpl(isWhitelist: Boolean, modifiers: String?) {
        val index = if (isWhitelist) allowRules else blockRules

        when {
            isEmpty() || startsWith('!') || startsWith('[') -> {
                // Comment or empty pattern, do nothing
            }

            startsWith("||") -> {
                val rawRuleBody = substring(2).trim()
                if (rawRuleBody.isEmpty() || rawRuleBody.contains('*')) {
                    return
                }
                val hasSeparatorAnchor = rawRuleBody.contains('^')
                if (hasSeparatorAnchor && rawRuleBody.substringAfter('^').isNotEmpty()) {
                    return
                }
                val domainSpec = rawRuleBody.substringBefore('^').trim()
                if (domainSpec.isEmpty()) return
                val slash = domainSpec.indexOf('/')
                val hostPart = (if (slash >= 0) domainSpec.substring(0, slash) else domainSpec).trim()
                val rawPath = if (slash >= 0) domainSpec.substring(slash) else null
                if (hostPart.isNotEmpty()) {
                    Rule.Domain(
                        domain = hostPart,
                        pathPrefix = rawPath,
                        hasSeparatorAnchor = rawPath != null && hasSeparatorAnchor,
                    ).withModifiers(modifiers)?.let(index::add)
                }
            }

            startsWith('|') -> {
                val rawUrl = substring(1).trim()
                if (rawUrl.contains('*')) return
                val url = rawUrl.removeSuffix("^").trim().toHttpUrlOrNull()
                if (url != null) {
                    Rule.ExactUrl(url).withModifiers(modifiers)?.let(index::add)
                }
            }

            !isWhitelist && startsWith("@@") -> {
                val inner = substring(2).trim()
                if (inner.isNotEmpty()) {
                    inner.addImpl(isWhitelist = true, modifiers = modifiers)
                }
            }

            startsWith("##") -> {
                // Cosmetic rules already skipped in add()
            }

            else -> {
                if (endsWith('*')) {
                    val prefix = dropLast(1)
                    if (prefix.isNotEmpty() && !prefix.contains('*')) {
                        Rule.Path(prefix, contains = true).withModifiers(modifiers)?.let(index::add)
                    }
                } else if (!contains('*')) { // wildcards in middle are not supported yet
                    Rule.Path(this, contains = false).withModifiers(modifiers)?.let(index::add)
                }
            }
        }
    }

    @CheckResult
    private fun Rule.withModifiers(options: String?): Rule? {
        if (options.isNullOrEmpty()) {
            return this
        }
        var script: Boolean? = null
        var thirdParty: Boolean? = null
        for (rawToken in options.split(',')) {
            val token = rawToken.trim()
            if (token.isEmpty()) continue
            if (token !in SUPPORTED_MODIFIERS) {
                return null
            }
            val isNot = token.startsWith('~')
            when (token.removePrefix("~")) {
                "script" -> script = !isNot
                "third-party" -> thirdParty = !isNot
            }
        }
        return Rule.WithModifiers(
            baseRule = this,
            script = script,
            thirdParty = thirdParty,
            domains = null,
            domainsNot = null,
        )
    }

    private class RuleIndex {

        private val exactRules = HashMap<String, MutableList<Rule>>()
        private val domainRules = HashMap<String, MutableList<Rule>>()
        private val pathRules = ArrayList<Rule>()

        fun add(rule: Rule) {
            when (val base = (rule as? Rule.WithModifiers)?.baseRule ?: rule) {
                is Rule.Domain -> domainRules.getOrPut(base.domain) { ArrayList(2) }.add(rule)
                is Rule.ExactUrl -> exactRules.getOrPut(base.url.toString()) { ArrayList(1) }.add(rule)
                is Rule.Path -> pathRules.add(rule)
                is Rule.WithModifiers -> Unit
            }
        }

        fun findMatch(context: RequestMatchContext): Rule? {
            exactRules[context.urlString]?.firstOrNull { it.matches(context) }?.let { return it }

            val host = context.url.host
            var startIndex = 0
            while (startIndex >= 0 && startIndex < host.length) {
                val candidate = if (startIndex == 0) host else host.substring(startIndex)
                domainRules[candidate]?.firstOrNull { it.matches(context) }?.let { return it }
                val nextDot = host.indexOf('.', startIndex)
                startIndex = if (nextDot >= 0) nextDot + 1 else -1
            }

            return pathRules.firstOrNull { it.matches(context) }
        }

        fun trimToSize() {
            exactRules.values.forEach { (it as? ArrayList)?.trimToSize() }
            domainRules.values.forEach { (it as? ArrayList)?.trimToSize() }
            pathRules.trimToSize()
        }
    }

    private companion object {
        val SUPPORTED_MODIFIERS = setOf("script", "third-party", "~script", "~third-party")
    }
}
