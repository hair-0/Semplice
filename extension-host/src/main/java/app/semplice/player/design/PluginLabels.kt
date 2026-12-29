package app.semplice.player.design

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import app.semplice.player.ai.AiFailure
import app.semplice.player.ai.AiIssue
import app.semplice.player.script.MissingPluginAccess
import app.semplice.player.script.PluginManifest

internal class Labels(val zh: Boolean) {
    operator fun invoke(cn: String, en: String) = if (zh) cn else en
    fun title(m: PluginManifest) = invoke(m.name, m.nameEn ?: m.name)
    fun detail(m: PluginManifest) = invoke(m.description, m.descriptionEn ?: m.description)
    fun grant(key:String) = when(key) {
        "network" -> invoke("访问声明的网站","Contact listed websites")
        "player" -> invoke("查看和控制播放","Read and control playback")
        "lyrics" -> invoke("读取歌词和建议修改","Read and propose lyrics")
        "library" -> invoke("查看曲库并建议修改","Read library and propose edits")
        "events" -> invoke("查看已启用插件、调用任务","List enabled plugins and invoke tasks")
        "storage" -> invoke("保存插件数据","Store private plugin data")
        "downloads" -> invoke("添加下载任务","Queue downloads")
        "ai" -> invoke("请求使用模型，可能产生费用","Request model calls, which may incur fees")
        "statistics" -> invoke("读取统计和修改记录","Read statistics and change history")
        else -> key
    }

    /** Never put arbitrary exception messages, provider paths or URLs in a dialog or another plugin. */
    fun error(e: Exception): String = when (e) {
        is MissingPluginAccess -> invoke("请在「插件管理 → 权限与签名」中授权", "Grant access in Plugin management → Access and signature") +
            " · " + grant(e.grant)
        is AiFailure -> when (e.issue) {
            AiIssue.CHANGED -> invoke("歌曲、歌词或封面已改变，或预览已过期。请重新预览。", "The song, lyrics or cover changed, or this preview expired. Review again.")
            AiIssue.NETWORK -> invoke("模型连接失败，请稍后重试。", "Cannot reach the model. Try again later.")
            AiIssue.RATE_LIMIT -> invoke("服务繁忙，请稍后重试。", "Rate limit reached. Try again later.")
            AiIssue.AUDIO_CONFIGURATION -> invoke("请在模型设置中配置听写服务。", "Configure transcription in model settings.")
            AiIssue.AUDIO -> invoke("无法读取或听写这首歌，请检查本地音频。", "Cannot read or transcribe this track. Check the local audio.")
            AiIssue.DISABLED -> invoke("请先启用 AI 曲库工具。", "Enable AI Library first.")
            AiIssue.PROTOCOL -> invoke("模型返回格式不符合要求，请重试或更换模型。", "Unexpected response format. Try again or switch models.")
            AiIssue.SOURCE -> invoke("来源暂时不可用，请稍后重试或选择其他来源。", "Source unavailable. Try again later or select another source.")
            AiIssue.AUTHENTICATION, AiIssue.CONFIGURATION -> invoke("请检查模型和密钥配置。", "Check your model and API key.")
        }
        else -> issue(e.message?.trim()?.removePrefix("Error: "))
    }

    private fun issue(code: String?): String = when (code) {
        "REMOVED_FEATURE" -> invoke("播放器已移除此功能，请更新插件。", "This feature has been removed. Update the plugin.")
        "COVER_MISSING" -> invoke("此版本没有可用的封面，请选择另一版本。", "This edition has no usable cover. Choose another edition.")
        "COVER_NETWORK" -> invoke("封面下载失败，请检查网络后重试。", "Cover download failed. Check your connection and retry.")
        "COVER_LIMIT" -> invoke("封面来源暂时限流，请稍后重试。", "The artwork provider is rate limiting requests. Try again later.")
        "NO_MATCH" -> invoke("没有可靠的匹配版本，请调整歌名或艺人后重试。", "No reliable edition found. Check the title and artist.")
        "DURATION_MISMATCH" -> invoke("候选版本的时长差异较大，请手动核对。", "The duration differs significantly. Review the edition manually.")
        "TIMING_MISMATCH" -> invoke("时间轴不完整或顺序异常，未应用校时。", "Incomplete or unordered timestamps. Timings were left unchanged.")
        "WORDS_CHANGED" -> invoke("排版结果改变了原文，未应用修改。", "Formatting altered the original words. Changes were discarded.")
        "NO_TRANSCRIPT" -> invoke("听写结果为空，请检查音频和听写服务。", "Empty transcript. Check the audio and transcription service.")
        "TEXT_LIMIT" -> invoke("文本过长，请缩短提示词或歌词后重试。", "The text is too long. Shorten the prompt or lyrics.")
        "EMPTY" -> invoke("请输入要执行的指令。", "Enter a request first.")
        "INVALID_LANGUAGE" -> invoke("请填写有效的语言代码，例如 zh-Hans 或 en。", "Enter a language code such as zh-Hans or en.")
        "CHANGED", "TASK_CHANGED" -> invoke("任务或所选歌曲已变化，请重新打开确认。", "The task or selection changed. Open it again to review.")
        "HOST_UPDATE_REQUIRED" -> invoke("请先更新播放器。", "Update the player first.")
        "version" -> invoke("请选择更新的版本","Choose a newer version")
        "LINE_MISMATCH" -> invoke("译文与原文行数或格式不符，请重试。","The translated lines do not match the original. Try again.")
        "NO_LYRICS" -> invoke("这首歌还没有歌词，请先导入或查找歌词。","Import or find lyrics for this track first.")
        "INVALID_LYRICS" -> invoke("歌词或时间轴无效，请选择其他版本。","Invalid lyrics or timing. Choose another edition.")
        "SAVE_FAILED" -> invoke("未能保存，原预览已保留。","Could not save. Your preview is still available.")
        "signature" -> invoke("签名无效或标识被保留","Invalid signature or reserved ID")
        "api" -> invoke("插件接口版本不兼容","Incompatible API")
        "domain" -> invoke("插件请求了未声明的域名或不安全的跳转","Unapproved domain or redirect")
        "address" -> invoke("DNS 返回不可用的地址，请检查代理或 VPN 分流","Check your DNS and VPN rules")
        "redirect" -> invoke("来源跳转异常，请尝试其他来源","Unexpected redirect. Try another source.")
        else -> invoke("操作失败，请检查插件、权限和连接","Check the plugin, permissions and connection")
    }
}

@Composable internal fun labels() = Labels(LocalConfiguration.current.locales[0].language == "zh")
