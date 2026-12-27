package com.passworked.pulsepop

import android.app.Activity
import android.media.AudioAttributes
import android.media.SoundPool
import android.util.Log
import androidx.compose.runtime.*
import kotlinx.coroutines.*

internal class Session(private val activity: Activity?, private val scope: CoroutineScope) {
    val display = Display()
    private val game = Game()
    private val sensors = Sensors()
    private val vision = Vision(scope,sensors)
    private val flash = Flash(display.root)
    private var current: Frame? = null
    private var focused: Target? = null
    private var active = false
    private var granted = false
    private var firstRequest = true
    private var readyAt = 0L
    private var nextCheck = 0L
    private var lastState = ""
    private var side = 1
    private var note = ""
    private var noteUntil = 0L
    private val sound = SoundPool.Builder().setMaxStreams(5).setAudioAttributes(
        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    ).build()
    private val sounds = activity?.let {
        listOf(R.raw.pulse,R.raw.hit,R.raw.burst).map { id -> sound.load(it,id,1) }
    }.orEmpty()

    var practice by mutableStateOf(false)
        private set
    var score by mutableIntStateOf(0)
        private set
    var streak by mutableIntStateOf(0)
        private set
    var gaze by mutableStateOf(false)
        private set
    var hint by mutableStateOf("正在连接头显与手柄")
        private set

    private fun notify(text: String) {
        note = text
        noteUntil = nowMs() + 1400
    }
    private fun request() {
        val missing = listOf(SPACE,EYES,CAMERA).filterNot { activity.allows(it) }.toTypedArray()
        if (activity != null && missing.isNotEmpty()) {
            hint = "请允许相机、空间和眼动权限"
            runCatching { activity?.requestPermissions(missing,73) }
                .onFailure { Log.w(TAG,"permission request failed",it) }
        }
    }

    fun resume() {
        if (active) return
        active = true
        readyAt = nowMs()+500
        nextCheck = 0
        sensors.start()
        Log.i(TAG,"Stage resumed")
    }
    fun pause() {
        if (!active) return
        active = false
        vision.stop()
        flash.reset()
        sensors.stop()
        display.reset()
        sound.autoPause()
        current = null
        focused = null
        Log.i(TAG,"Stage paused")
    }
    fun close() {
        pause()
        flash.close()
        display.close()
        sound.release()
    }
    private fun permissions() {
        granted = activity.allows(SPACE)
        if (activity.allows(EYES)) sensors.enableEyes()
        if (activity != null && activity.allows(CAMERA) && !practice) {
            vision.start(activity) { game.observePeople(it,nowMs()) }
        } else vision.stop()
    }

    fun switchMode(): Boolean {
        val view = current?.view?.ray ?: return false
        flash.reset()
        practice = !practice
        display.reset()
        focused = null
        noteUntil = 0
        if (practice) game.practice(view,nowMs()) else game.clear()
        permissions()
        Log.i(TAG,"practice=$practice")
        return true
    }
    private fun rescan(now: Long) {
        if (practice) { game.practice(current!!.view.ray,now); return }
        if (!activity.allows(CAMERA)) { request(); return }
        if (vision.error || now-vision.last > 2500) {
            vision.stop()
            permissions()
        }
        notify("正在扫描人物轮廓")
    }

    private fun fire(hand: Ray, frame: Frame, now: Long) {
        val lock = game.aim(hand,frame.gaze,focused)
        val t = lock?.target
        val burst = game.fire(t,now)
        t?.box?.cutout?.vertices?.let { flash.show(it,now) }
        display.shot(hand,t,burst,now)
        val effect = when { burst -> 2; t != null -> 1; else -> 0 }
        sounds.getOrNull(effect)?.let { sound.play(it,.52f,.52f,1,0,1f) }
        if (burst) notify("击破！  +1")
        Log.i(TAG,"fire side=$side hit=${t!=null} mask=${t?.box?.cutout!=null} kind=${t?.kind} assisted=${lock?.assisted==true} hp=${t?.hp} score=${game.score}")
    }

    fun frame() {
        if (!active) return
        val now = nowMs()
        flash.update(now)
        if (now < readyAt) return
        if (firstRequest) { firstRequest = false; request() }
        if (now >= nextCheck) {
            permissions()
            nextCheck = now+800
        }
        val frame = sensors.frame(now)
        current = frame
        if (frame == null) {
            flash.reset()
            hint = "请戴好头显，等待定位"
            return
        }
        game.tick(now)
        while (true) {
            val p = sensors.poll() ?: break
            if (now-p.time > 200 || p.time < readyAt) continue
            side = p.side
            when (p.action) {
                Action.MODE -> switchMode()
                Action.ACCESS -> if (!granted || !activity.allows(EYES) || !activity.allows(CAMERA)) request()
                Action.MARK -> rescan(now)
                Action.FIRE -> frame.hand(side)?.let { fire(it,frame,now) }
            }
        }
        if (frame.hand(side) == null && frame.hand(1-side) != null) side = 1-side
        val hand = frame.hand(side)
        val lock = hand?.let { game.aim(it,frame.gaze,focused) }
        focused = lock?.target
        var visible = 0
        var estimated = false
        game.targets.forEachIndexed { slot, target ->
            val cutout = target?.takeIf { it.visible }?.box?.cutout
            if (cutout != null) {
                visible++
                if (cutout.estimated) estimated = true
            }
            flash.outline(slot,cutout?.edges,target != null && target === focused)
        }
        display.draw(frame,game,hand,lock,now)
        score = game.score
        streak = game.streak
        gaze = frame.gaze != null
        val update = when {
            now < noteUntil -> note
            practice -> "按下摇杆返回实景 · A / X 重置"
            !activity.allows(CAMERA) -> "请按握把键允许相机 · 摇杆练习"
            vision.error || (now-readyAt > 5000 && now-vision.last > 3000) -> "人物识别暂停 · A / X 重新连接"
            vision.last == 0L -> "正在启动人物识别"
            lock?.assisted == true -> "眼追已锁定 · 扣动扳机"
            lock != null -> "轮廓已锁定 · 扣动扳机"
            visible > 0 && hand == null -> "已抠出 ${visible} 人 · 请连接手柄"
            visible > 0 && estimated -> "已抠出 ${visible} 人 · 距离估算中"
            visible > 0 -> "已抠出 ${visible} 人 · 青色轮廓表示锁定"
            game.targets.any { it?.hp == 0 } -> "已击破 · 等待重生"
            vision.count > 0 -> "已发现人物 · 正在定位"
            else -> "未发现人物 · 请让同伴进入视野"
        }
        if (update != hint || now >= stateAt) {
            hint = update
            display.status("击破 $score，连击 $streak，$hint")
            stateAt = now+300
            val state = "auto=${game.targets.count { it?.visible==true && it.kind==Kind.AUTO }} space=$granted eyeAuth=${activity.allows(EYES)} gaze=$gaze left=${frame.left!=null} right=${frame.right!=null}"
            if (state != lastState) { Log.i(TAG,state); lastState = state }
        }
    }
    private var stateAt = 0L
}
