package app.semplice.player

import android.graphics.RuntimeShader
import androidx.test.filters.SdkSuppress
import app.semplice.player.design.DISPERSION
import app.semplice.player.design.LUMINANCE_GUARD
import org.junit.Test

class GlassShaderTest {
    @SdkSuppress(minSdkVersion = 33)
    @Test fun compileLiveGlassAndContrastShaders() {
        RuntimeShader(DISPERSION).apply {
            setFloatUniform("dimensions", 220f, 96f)
            setFloatUniform("inset", 0f)
            setFloatUniform("pull", .5f, .4f)
            setFloatUniform("edgeWidth", 12f)
            setFloatUniform("amount", .7f)
        }
        RuntimeShader(LUMINANCE_GUARD).apply {
            setFloatUniform("opacity", .6f)
            setFloatUniform("base", .1f, .1f, .12f)
            setFloatUniform("lightMode", 0f)
            setFloatUniform("limit", .178f)
        }
    }
}
