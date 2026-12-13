package app.semplice.player.design

import androidx.core.graphics.createBitmap
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import app.semplice.player.data.SpriteSheet
import app.semplice.player.data.StageSky
import kotlin.math.*

/** An original, 64-pixel-tall diorama. Only the visible ribbon owns a framebuffer. */
internal class PixelStage {
    private val brush = Paint(0).apply { isFilterBitmap = false }
    private val source = Rect()
    private val target = RectF()
    private var w = 0
    private var t = 0
    private lateinit var frame: Bitmap
    private lateinit var c: Canvas
    private val ink = 0x282442
    private val cream = 0xffebc7
    private val wood = 0x733854
    private val copper = 0xb55b55
    private val gold = 0xffbf64
    private val ice = 0xb0eeef
    private val skin = 0xffd8b2

    fun paint(dst: Canvas, width: Float, height: Float, elapsed: Long, hero: Int, period: Int, sprite: SpriteSheet?,
        sky: StageSky = StageSky.LOCAL, holiday: Boolean = false, playing: Boolean = false, beat: Float = 0f,
        tapped: Float = 0f) {
        if (height <= 0f || width <= 0f) return
        val next = (width * 64 / height).roundToInt().coerceIn(96, 768)
        if (next != w) {
            w = next
            frame = createBitmap(w, 64)
            c = Canvas(frame)
        }
        t = (elapsed / 83L).toInt()
        val interior = period == 3 || hero == 2 && period != 0
        if (interior) room(hero, period) else {
            landscape(period, hero)
            if (hero == 1) shrine(period)
            if (hero == 0) balcony(period)
        }
        val x = w / 2
        atmosphere(sky, holiday, interior)
        val bounce = ((if (playing) beat * 2f else 0f) + tapped * 4f).roundToInt().coerceIn(0, 6)
        c.save()
        c.translate(0f, -bounce.toFloat())
        if (sprite != null) {
            val sheet = sprite.bitmap
            val sw = sheet.width / sprite.spec.frames
            val sh = sheet.height / sprite.spec.rows
            val sx = ((elapsed * sprite.spec.fps / 1000) % sprite.spec.frames).toInt() * sw
            val sy = (period % sprite.spec.rows) * sh
            val scale = min(45f / sh, 78f / sw)
            source.set(sx, sy, sx + sw, sy + sh)
            target.set(x - sw * scale / 2, 55f - sh * scale, x + sw * scale / 2, 55f)
            brush.color = Color.WHITE
            c.drawBitmap(sheet, source, target, brush)
        } else when (hero) {
            0 -> singer(x, period)
            1 -> if (period == 3) gathering(x) else keeper(x, period)
            2 -> if (period == 3) gathering(x) else apprentice(x, period)
        }
        c.restore()
        if (playing) {
            repeat(3) { i ->
                val tick = (t + i * 9) % 27
                note(x + 19 + wave(tick + i * 3, 5) + i * 4, 36 - tick, if (i == 1) gold else cream)
            }
        }
        if (tapped > 0f) {
            val reach = (20 + (1f - tapped) * 20f).roundToInt()
            repeat(5) { i -> sparkle(x - reach + i * reach / 2, 20 - wave(i * 4, 8, .19) + i % 2, gold) }
        }
        for (i in 0 until w / 20) {
            val y = (i * 29 + t / 2) % 63
            val px = (i * 71 + if (interior) t / 4 else t) % w
            if (abs(px - x) < 16) continue
            if (interior || hero != 1) {
                if ((i * 73 + t) % 33 < 6) sparkle(px, y, cream)
            } else {
                r(px, y, 2, 1, 0xffb7c7)
                r(px + 1, y - 1, 2, 1, 0xffd5c9)
            }
        }
        brush.color = Color.WHITE
        target.set(0f, 0f, width, height)
        dst.drawBitmap(frame, null, target, brush)
    }

    private fun atmosphere(sky: StageSky, holiday: Boolean, interior: Boolean) {
        val horizon = if (interior) 14 else 40
        when (sky) {
            StageSky.SNOW, StageSky.RAIN, StageSky.STORM -> repeat(w / 5) { i ->
                val snow = sky == StageSky.SNOW
                val column = (i * 61 + if (snow) wave(i + t, 4) + 4 else t / 2) % w
                val row = (i * 37 + t * if (snow) 1 else 4) % horizon
                if (snow) r(column, row, if (i % 5 == 0) 2 else 1, 1, cream)
                else line(column, row, -1, 3, if (sky == StageSky.STORM) 0xb1bfdf else 0xd2e5ff)
            }
            StageSky.CLOUDS -> repeat(4) { i ->
                val column = (i * 71 + t / 5) % (w + 40) - 20
                val row = 4 + i % 3 * 3
                r(column - 12, row, 23, 2, 0xb2c7e3)
                r(column - 7, row - 2, 12, 3, 0xdde4f2)
            }
            StageSky.CLEAR -> sparkle(w / 5, 6 + wave(t, 1), cream)
            StageSky.LOCAL -> Unit
        }
        if (holiday) {
            for (i in 0..w step 9) {
                val row = 2 + wave(i, 2, .10)
                r(i, 0, 1, row + 2, wood)
                disc(i, row + 3, 2, if ((i + t / 15) % 2 == 0) 0xf77a63 else gold)
            }
        }
    }

    private fun r(x: Int, y: Int, width: Int, height: Int, rgb: Int) {
        brush.color = rgb or 0xff000000.toInt()
        c.drawRect(x.toFloat(), y.toFloat(), (x + width).toFloat(), (y + height).toFloat(), brush)
    }
    private fun line(x: Int, y: Int, dx: Int, dy: Int, color: Int, size: Int = 1) {
        val steps = max(abs(dx), abs(dy)).coerceAtLeast(1)
        for (i in 0..steps) r(x + i * dx / steps, y + i * dy / steps, size, size, color)
    }
    private fun disc(x: Int, y: Int, radius: Int, color: Int) {
        for (j in -radius..radius) {
            val h = sqrt((radius * radius - j * j).toDouble()).roundToInt()
            r(x - h, y + j, 2 * h + 1, 1, color)
        }
    }
    private fun sparkle(x: Int, y: Int, color: Int) {
        r(x - 1, y, 3, 1, color)
        r(x, y - 2, 1, 5, color)
    }
    private fun wave(phase: Int, amplitude: Int, frequency: Double = .24) =
        (sin((t + phase) * frequency) * amplitude).roundToInt()

    private fun landscape(p: Int, hero: Int) {
        val sky = when (p) {
            0 -> intArrayOf(0x358ade,0x55b8f4,0x82d5fa,0xa3e4fb,0xc4f2f9,0xffeabd)
            1 -> intArrayOf(0x606dd0,0x699fed,0x82c6fb,0xb8e6fd,0xfce5da,0xffce9c)
            2 -> intArrayOf(0x7553ad,0xab61ad,0xe77ca0,0xff9d85,0xffbd70,0xffdb83)
            else -> intArrayOf(0x191944,0x2c2564,0x373677,0x344684,0x5774a4,0x88b4c5)
        }
        r(0, 0, w, 64, sky.last())
        for (i in 0..4) r(0, i * 7, w, 7, sky[i])
        val sun = w * 3 / 4
        disc(sun, if (p == 2) 30 else 16, if (p == 2) 12 else 8, if (p == 3) ice else 0xfff9cd)
        if (p == 3) {
            disc(sun - 3, 13, 7, sky[1])
            for (i in 0..w / 6) r(i * 41 % w, i * 17 % 32, 1, 1, cream)
        } else for (i in 0..w / 45) {
            val x = (i * 61 + (if (hero == 2) t else t / 5)) % (w + 42) - 21
            val y = 4 + (i * 13) % 25
            val color = if (p == 2) 0xffbf96 else 0xfff9ec
            for (j in 0..2) r(x - 6 - 4*j, y + j * 2, 9 + j * 10, 2, color)
            r(x + 3, y + 2, 7, 2, color)
            r(x - 17, y + 6, 25, 1, sky[4])
            r(x + 12, y + 8, 11, 1, color)
        }
        for (layer in 0..1) for (x in 0..w step 2) {
            val a = x - (if (hero == 2) t * (layer + 1) else 0) + 37 * layer
            val y = 38 + layer * 8 + abs(a % 59 - 29) / 5 + (sin(a * .11) * 5 + sin(a * .32)).toInt()
            val tone = when {
                p == 2 -> if (layer == 0) 0xb95e89 else 0x694784
                p == 3 -> if (layer == 0) 0x313461 else ink
                layer == 0 -> 0x5dacbc
                else -> 0x317a85
            }
            r(x, y, 2, 64, tone)
            if (layer == 1 && p < 2) r(x, y, 2, 3, 0x7bbc83)
        }
        if (hero == 0) for (i in 0..w / 10) {
            val y = 41 + 7 * i % 13
            r(i*10, y, 9, 25, if (p < 2) 0x455f91 else 0x433769)
            r(i*10 + 2, y - 2, 3, 2, ink)
            for (j in 1..4) r(i*10 + j%2*4 + 1, y + j*3, 2, 2, if (p < 2) ice else gold)
        }
    }

    private fun balcony(p: Int) {
        for (x in w / 2 % 23 - 12..w step 23) {
            r(x, 34, 4, 30, ink)
            r(x + 1, 34, 1, 30, 0x62638a)
        }
        for (y in listOf(33, 53)) {
            r(0, y, w, 4, ink)
            r(0, y, w, 1, if (p == 2) gold else ice)
        }
        r(0, 60, w, 4, 0x464771)
        for (i in 0..w / 4) {
            val y = 59 + (i * 37 % 5)
            r(i*4, y, 3, 5, if (p == 2) ink else 0x2a6066)
            if (i % 3 == 0) r(i*4, y - 2, 2, 2, if (p == 2) 0xf77a72 else cream)
        }
    }

    private fun shrine(p: Int) {
        val mid = w / 2
        val wall = if (p == 0) 0xe3c8b6 else 0x9c7581
        r(0, 43, w, 21, wall)
        for (j in 0..2) {
            r(0, 45+j*7, w, 3, 0x735571)
            r(0, 45+j*7, w, 1, cream)
        }
        for (d in listOf(-1, 1)) {
            val x = mid + d * (w / 2 - 24)
            r(x - 5, 3, 9, 43, 0x51416c)
            for (i in 0..17) {
                val a = x + (i*23%53) - 26
                val y = i * 7 % 20
                disc(a, y, 8, 0xc45687)
                disc(a, y-3, 7, 0xf38caa)
                r(a - 4, y-9, 7, 3, 0xffc4ba)
            }
            val col = mid + d * 38
            r(col-4, 3, 8, 42, 0xab3c49)
            r(col-3, 3, 3, 40, 0xe86552)
            r(col-6, 39, 12, 6, ink)
            val lamp = col + d * 15
            r(lamp-1, 10, 2, 11, ink)
            r(lamp-6, 16, 12, 14, ink)
            r(lamp-7, 18, 14, 10, 0xe95a54)
            r(lamp-4, 18, 4, 10, gold)
            r(lamp-1, 30, 2, 5, gold)
        }
        r(mid-61, 1, 122, 5, ink)
        r(mid-55, 6, 110, 4, copper)
        r(mid-48, 12, 96, 3, 0xd55042)
        r(mid-49, 12, 98, 1, gold)
        if (p == 1) for (x in mid-33..mid+31 step 6) {
            r(x, 15, 6, 28, wood)
            r(x, 15, 3, 28, 0x90494c)
        }
    }

    private fun room(hero: Int, p: Int) {
        val x = w / 2
        landscape(3, 0)
        for (i in 0..w step 26) {
            r(i, 0, 3, 52, ink)
            r(i, 0, 1, 52, copper)
        }
        r(0, 6, w, 3, ink)
        r(0, 46, w, 18, wood)
        r(0, 46, w, 2, gold)
        for (d in listOf(-1,1)) {
            val left = if (d < 0) 0 else x + 52
            if (hero == 0) {
                for (i in 0..8) {
                    val edge = x + (w/2 - i*4) * d
                    r(edge - 3, 0, 6, 51 - i*4, if (i%2 == 0) 0x5e3a70 else 0x824470)
                }
                val pot = x + d*(x-28)
                for (i in -2..2) line(pot,48,i*5,-17 + i*i*2, if (i%2 == 0) 0x397375 else 0x5b9893,3)
                r(pot-5,43,11,7,copper)
                r(pot-6,43,13,2,gold)
            } else {
                r(left, 0, x-52, 50, ink)
                val colors = intArrayOf(wood,copper,0x3f7881,0xb87759,0x795382)
                for (i in 0..2) {
                    val y = 16 + i*15
                    for (j in 0 until (x-52)/5) {
                        val a = left + j*5
                        val b = 7 + (j*71 + i*3) % 6
                        r(a, y-b, 4, b, colors[(j*3+i)%5])
                        r(a, y-b+2, 3, 1, gold)
                    }
                    r(left, y, x-52, 2, copper)
                }
            }
        }
        if (hero != 0 && p < 3) {
            r(x-51,0,103,46,0x56344e)
            for (i in -3..3) {
                val a = x+14*i
                r(a-6,3,12,41,if (p==1) 0xffcb84 else 0xe28c65)
                r(a-6,3,12,3,0xcd6451)
                for (j in 0..2) r(a-6,13+j*11,12,1,0x9e5c57)
            }
        }
        for (i in 0..w/14) {
            val a = i*14
            val y = 5 + wave(i, 2, .1)
            r(a, 0, 1, y, ink)
            disc(a,y,2,0xff9460)
            r(a,y-1,1,2,cream)
        }
    }

    // Coordinates at the centre of the face. Accessories follow the same pose
    // as the head, while gravity and cloth sway are animated independently.
    private val fringes = arrayOf(
        "..XXXXXXXXXXX..",
        ".XhhhhhhhhhddX.",
        "XhhllllhhhhhddX",
        "XhlhhhhhhhhlhdX",
        "XhhhhhhdhhhhhXX",
        "Xhhhdhdd.hhhddX",
        "Xhhd.hd...hhd.X",
        "Xhd..d.....hd.X",
        "Xd..........d.X"
    )
    private fun person(x: Int, y: Int, id: Int, back: Boolean = false, phones: Boolean = false, sitting: Boolean = false) {
        val hair = when(id) { 0 -> 0xff8863; 1 -> 0x454475; 2 -> 0xa45749; 3 -> 0xf2bf64; else -> 0x5ea898 }
        val dark = when(id) { 0 -> 0xbd475d; 1 -> 0x292746; 2 -> 0x673047; else -> 0x4c435f }
        val coat = when(id) { 0 -> 0x336286; 1 -> 0xb13967; 2 -> 0x434067; 3 -> 0x426358; else -> 0xab555f }
        val cloth = if (id == 2) 0x57c5a4 else cream
        if (!sitting) {
            for (d in listOf(-1,1)) {
                r(x+d*3-1,y+17,3,9,cream)
                r(x+d*3-2,y+24,5,3,ink)
            }
        }
        if (id == 0) {
            val drift = wave(0, 2)
            for (i in 0..6) {
                val a = x-10 - i + drift*i/6
                r(a,y+i*2-3,7,5,dark)
                r(a+1,y+i*2-3,4,4,hair)
            }
            r(x-10,y-4,4,5,ice)
        }
        r(x-6, y+6, 13, 13, ink)
        r(x-5,y+6,11,9,cloth)
        for (i in 0..3) r(x-5-i,y+14+i*2,11+i*2,2,coat)
        r(x-7,y+19,15,1,gold)
        r(x-5,y+12,11,2,coat)
        line(x-4,y+6,4,4,coat,2)
        line(x+4,y+6,-4,4,coat,2)
        r(x,y+10,2,3,gold)
        r(x-7,y-5,15,12,ink)
        r(x-8,y-2,17,6,dark)
        r(x-6,y-5,13,11,skin)
        if (back) {
            r(x-7,y-4,15,10,hair)
            r(x-7,y+4,15,3,dark)
        } else {
            for (d in listOf(-1,1)) {
                val eye = x+3*d-1
                r(eye,y,2,if ((t+id*8)%51 < 3) 1 else 3,ink)
                r(eye,y,1,1,0xffffff)
                r(x+d*5-1,y+3,2,1,0xfe897e)
            }
            r(x,y+4,2,1,copper)
        }
        for ((j,row) in fringes.withIndex()) for (i in row.indices) {
            val color = when(row[i]) { 'X' -> ink; 'h' -> hair; 'l' -> if (id==1) 0x9585c5 else 0xffc38a; 'd' -> dark; else -> continue }
            r(x+i-7,y+j-9,1,1,color)
        }
        if (id == 1) {
            disc(x+6,y-5,3,gold)
            sparkle(x+6,y-5,cream)
            r(x+8,y-2,1,6,gold)
        }
        if (id == 2) {
            for (i in 0..9) r(x-i+5-i/2,y-15+i,i*2+2,1,0x363050)
            r(x-7,y-8,16,2,0x5bb2a4)
            r(x-12,y-6,25,2,ink)
            sparkle(x+5,y-8,gold)
        }
        if (phones) {
            r(x-5,y-11,11,2,ink)
            for (side in listOf(-1,1)) {
                line(x+side*5,y-10,side*3,6,ink,2)
                r(x+side*8-2,y-4,5,9,ink)
                r(x+side*8-1,y-2,3,5,ice)
            }
        }
    }
    private fun note(x: Int, y: Int, color: Int) {
        r(x,y,3,2,color)
        r(x+2,y-6,1,7,color)
        r(x+3,y-6,3,2,color)
    }
    private fun singer(x: Int, p: Int) {
        val bob = wave(0, 1)
        if (p == 0) {
            person(x,32+bob,0)
            r(x,36+bob,2,if (t%7 < 3) 2 else 1,wood)
            line(x+4,40+bob,6,-4,cream,3)
            line(x+12,42+bob,-5,-7,ink,2)
            disc(x+7,35+bob,2,ink)
            line(x-5,40+bob,-9,-4+wave(3,3),cream,3)
        } else {
            val y = when(p) { 1 -> 15; 2 -> 22; else -> 28 } + bob
            person(x,y,0,p==2,p==3,true)
            if (p == 2) {
                r(x-12,33,25,3,cream)
                r(x-8,33,17,4,0xff8863)
                r(x-9,36,18,2,0xbd475d)
                for (d in listOf(-1,1)) r(x+d*4-1,43,3,17,ink)
            } else for (d in listOf(-1,1)) {
                val swing = wave(d*5,4)
                line(x+d*4,y+20,swing,9,cream,3)
                r(x+d*4+swing-1,y+29,5,3,ink)
            }
        }
        if (p != 2) for (i in 0..2) note(x + 16 + i*10, 25 - (t/2 + i*7)%17, if (i == 0) gold else cream)
    }

    private fun keeper(x: Int, p: Int) {
        val a = wave(0,4)
        if (p == 0) {
            person(x,30+wave(0,1),1)
            line(x+6,34,10+a,20,wood,2)
            for (i in -3..4) line(x+13+a,50,i+3,8,if (i%2==0) gold else copper)
            r(x+11+a,52,8,2,wood)
            for (i in 1..8) r(x+22+i*2+a,54+i*7%6,3,1,0xcd613f)
        } else if (p == 1) {
            person(x,29+wave(5,1),1,back = t%28 in 9..19)
            for (d in listOf(-1,1)) {
                val dx = (cos(t * Math.PI / 14)*16).roundToInt()*d
                line(x,37,dx,4*d,cream,4)
                r(x+dx-1,37+d*4,6,9,cream)
                r(x+dx-1,44+d*4,6,2,0xb13967)
                line(x+dx,37+d*4,d*7,-8,gold,2)
                sparkle(x+dx+d*7,29+d*4,cream)
            }
        } else {
            person(x,27+wave(0,1),1,phones = true,sitting = true)
            r(x-4,47,3,10,ink)
            r(x+1,47,3,10,ink)
            note(x+14,24+a,cream)
        }
    }
    private fun book(x: Int, y: Int) {
        r(x-10,y,21,8,wood)
        r(x-9,y,19,6,cream)
        r(x,y,1,7,copper)
        for (i in 0..2) {
            r(x-8,y+1+i*2,6,1,0xc98770)
            r(x+2,y+1+i*2,6,1,0xc98770)
        }
        if (t%48 < 10) line(x,y+5,8-t%48*2,-6,0xfffde2,2)
    }
    private fun apprentice(x: Int, p: Int) {
        if (p == 0) {
            val y = 22 + wave(0,3,.16)
            for (i in -4..4) line(x-15,y+17,-18,i+3,if (i%2==0) gold else copper)
            line(x-17,y+16,39,-6,wood,3)
            r(x-19,y+15,4,7,wood)
            person(x,y,2,sitting = true)
            line(x+2,y+18,5,8,ink,3)
            line(x-4,y+7,-22,wave(2,2),0x65ccab,3)
            sparkle(x-36,y+18,gold)
        } else {
            person(x-15,28+wave(0,1),2)
            person(x+16,28+wave(5,1),if (p==1) 4 else 3)
            r(x-42,47,85,17,wood)
            r(x-42,47,85,2,gold)
            if (p == 1) {
                book(x-14,42)
                book(x+15,42)
                for (i in 0..2) r(x+29-i,44-i*4,12,3,if (i==1) copper else ink)
            } else {
                val y = 30+wave(1,3)
                line(x+11,35,-10,-15,cream,2)
                line(x-4,20,10,0,wood,2)
                for (d in listOf(-1,1)) line(x+d*4,21,0,y-18,cream)
                disc(x,y,4,0xffba5d)
                r(x-2,y,5,3,skin)
                r(x-3,y+4,7,6,0xe35767)
                r(x-5,y+9,11,2,cream)
            }
        }
    }
    private fun gathering(x: Int) {
        for (i in -2..2) person(x+23*i,26+wave(i*7,1),when (i) { -1 -> 1; 1 -> 2; 0 -> 4; else -> 3 }, sitting = true)
        r(x-63,42,126,11,copper)
        r(x-63,53,126,3,ink)
        for (d in listOf(-1,1)) {
            r(x+d*54,55,5,9,ink)
            val px = x+d*22
            val y = 42+wave(d*5,3)
            r(px-4,y,8,5,cream)
            r(px-3,y+1,6,1,wood)
            r(px-4,y+3,8,1,0x529897)
            for (i in 0..2) r(px+i-1,y-4-i*2,1,2,cream)
        }
        disc(x,44,5,ice)
        r(x-2,36,5,7,ice)
        r(x-3,36,7,2,cream)
        r(x-3,43,7,2,wood)
        note(x+37,16+wave(0,2),cream)
    }
}
