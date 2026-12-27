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
    private val room = Room(scope)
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
    private var pendingMark: Job? = null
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
        pendingMark?.cancel()
        vision.stop()
        room.stop()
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
            vision.start(activity) { game.observe(it,nowMs()) }
        } else vision.stop()
        if (granted && !practice) {
            room.start({ current?.view?.ray }) { scan ->
                if (nowMs()-vision.last > 1800 || game.targets.none { it?.box?.cutout != null }) {
                    game.observe(scan.candidates,scan.time)
                }
            }
        } else room.stop()
    }

    fun switchMode(): Boolean {
        val view = current?.view?.ray ?: return false
        pendingMark?.cancel()
        practice = !practice
        display.reset()
        focused = null
        noteUntil = 0
        if (practice) game.practice(view,nowMs()) else game.clear()
        permissions()
        Log.i(TAG,"practice=$practice")
        return true
    }
    private fun mark(ray: Ray, now: Long) {
        if (practice) { game.practice(current!!.view.ray,now); return }
        val existing = game.aim(ray,null)?.target
        if (existing?.kind == Kind.MARK) {
            game.targets[existing.slot] = null
            notify("标记已移除")
            return
        }
        if (!granted) { request(); return }
        val scan = room.latest
        if (scan == null || scan.faces.isEmpty() || now-scan.time > 2000) {
            notify("还没有网格，请缓慢扫过物品")
            return
        }
        if (existing != null) { notify("物品已有血条"); return }
        pendingMark?.cancel()
        pendingMark = scope.launch {
            val at = withContext(Dispatchers.Default) { ray.nearest(scan.faces)?.let { ray.at(it) } }
            val eye = current?.view?.ray?.origin ?: return@launch
            when {
                at == null || (at-eye).length() !in .35f..3.5f -> notify("请对准附近已扫描的实物表面")
                game.mark(at,nowMs()) -> notify("已补标 · 再按 A / X 移除")
                else -> notify("已有标记或目标已满")
            }
        }
    }

    private fun fire(hand: Ray, frame: Frame, now: Long) {
        val lock = game.aim(hand,frame.gaze,focused)
        val t = lock?.target
        val burst = game.fire(t,now)
        if (t != null) {
            val box = t.box
            val points = box.cutout?.vertices
            if (points != null) flash.show(points,now)
            else if (t.kind != Kind.PRACTICE) room.latest?.let { scan ->
                scope.launch {
                    val clipped = withContext(Dispatchers.Default) { surface(box,scan.faces,frame.view.ray.origin) }
                    if (active && !practice && nowMs()-now < 100) flash.show(clipped,nowMs())
                }
            }
        }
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
        if (frame == null) { hint = "请戴好头显，等待定位"; return }
        game.tick(now)
        while (true) {
            val p = sensors.poll() ?: break
            if (now-p.time > 200 || p.time < readyAt) continue
            side = p.side
            when (p.action) {
                Action.MODE -> switchMode()
                Action.ACCESS -> if (!granted || !activity.allows(EYES) || !activity.allows(CAMERA)) request()
                Action.MARK -> frame.hand(side)?.let { mark(it,now) }
                Action.FIRE -> frame.hand(side)?.let { fire(it,frame,now) }
            }
        }
        if (frame.hand(side) == null && frame.hand(1-side) != null) side = 1-side
        val hand = frame.hand(side)
        val lock = hand?.let { game.aim(it,frame.gaze,focused) }
        focused = lock?.target
        display.draw(frame,game,hand,lock,now)
        score = game.score
        streak = game.streak
        gaze = frame.gaze != null
        val update = when {
            now < noteUntil -> note
            !granted && !activity.allows(CAMERA) && !practice -> "握把键请求授权 · 按下摇杆练习"
            hand == null -> "请连接手柄，保持在追踪范围内"
            practice -> "按下摇杆返回实景 · A / X 重置"
            vision.error && !granted -> "相机暂不可用 · 按下摇杆练习"
            room.fault && now-vision.last > 1800 -> "空间数据暂不可用 · 按下摇杆练习"
            lock?.assisted == true -> "眼追已锁定 · 扣动扳机"
            lock?.target?.kind == Kind.MARK -> "扳机射击 · A / X 移除标记"
            lock != null -> "已锁定 · 扣动扳机"
            game.targets.any { it?.visible == true } -> "瞄准血条下方的物品，扣动扳机"
            now / 4800 % 2 == 0L -> "缓慢扫过桌面 · A / X 可补标"
            !activity.allows(CAMERA) -> "按握把键开启相机自动抠像"
            vision.error -> "相机不可用 · 空间网格扫描中"
            else -> "看向桌面小物 · 按下摇杆练习"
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
