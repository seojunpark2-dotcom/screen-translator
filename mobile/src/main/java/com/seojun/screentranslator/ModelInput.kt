package com.seojun.screentranslator

import java.util.Locale

internal data class TranslationPair(val source: String, val target: String)

/** The two dedicated translation bundles expect a single user message, without a system turn. */
internal data class ModelInput(val system: String?, val user: String) {
    companion object {
        const val ASSISTANT_NOTICE = "번역 전용 모델입니다. 질문과 요약에는 Gemma 4 E2B 또는 Qwen3 4B를 선택하세요."
        const val STYLE_NOTICE = "TranslateGemma는 기본 문장 번역 전용입니다. 문체·교정·문맥 설정을 사용하려면 다른 모델을 선택하세요."
        private val language = Regex("[a-z]{2,3}(-[A-Za-z]{2,4})?")
        fun isTranslateGemma(filename: String?) = filename?.startsWith("translategemma-") == true

        fun format(filename: String, task: String, text: String, languages: TranslationPair?): ModelInput {
            val tg = isTranslateGemma(filename)
            if (!tg && !filename.startsWith("Hy-MT3-")) return ModelInput(task, text)
            val pair = checkNotNull(languages) { ASSISTANT_NOTICE }
            require(language.matches(pair.target)) { "번역 언어를 지정하세요." }
            if (tg) {
                require(language.matches(pair.source)) { "원문 언어를 직접 선택하세요." }
                // The embedded template splits fields at literal tags. Keep text from becoming a tag.
                val content = text.replace('<','＜').replace('>','＞')
                return ModelInput(null, "<src>${pair.source}</src><dst>${pair.target}</dst><text>$content</text>")
            }
            val target = Locale.forLanguageTag(pair.target).getDisplayLanguage(Locale.ENGLISH)
            return ModelInput(null, "Please translate the following text into $target. " +
                "Note that the translation style must strictly conform to [$task]:\n$text")
        }
    }
}
