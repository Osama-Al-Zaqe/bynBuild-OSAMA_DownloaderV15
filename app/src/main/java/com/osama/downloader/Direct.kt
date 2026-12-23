package com.osama.downloader

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * إرسال واستقبال مباشر بين جهازين على نفس الشبكة (Wi-Fi أو نقطة اتصال):
 * المستقبِل يفتح شاشة الاستقبال فيظهر لدى المرسِل تلقائيًا (NSD) أو بعنوانه اليدوي،
 * ثم يوافق على الطلب فتُرسل الحزمة بنفس تنسيق ZIP مباشرة عبر الاتصال بلا أي ملف وسيط،
 * وتُستورد فورًا في مجلد كل قناة مع الأغلفة. الاتصال غير مشفّر لكنه لا يقبل إلا عناوين الشبكة المحلية.
 */
object Direct {
    const val SERVICE = "_osamadl._tcp."
    private const val MAGIC = "OSAMA-DIRECT-1"

    /** منفذ إعلان UDP (بث على الشبكة المحلية) كطريقة اكتشاف ثانية، لأن بعض الشبكات تحجب mDNS الخاص بـ NSD. */
    const val BEACON_PORT = 41999

    class Offer(val sender: String, val count: Int, val bytes: Long)
    class Peer(val name: String, val host: String, val port: Int)

    fun deviceName(): String = Build.MODEL.orEmpty().take(30).ifBlank { "Android" }

    /** عناوين هذا الجهاز على الشبكة المحلية، للإدخال اليدوي عند تعذر الاكتشاف التلقائي. */
    fun localAddresses(): List<String> {
        val found = mutableListOf<String>()
        try {
            for (network in NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()) {
                if (!network.isUp || network.isLoopback) continue
                for (address in network.inetAddresses.toList()) {
                    val host = address.hostAddress ?: continue
                    if (address is Inet4Address && isPrivateIpv4(host)) found += host
                }
            }
        } catch (e: Exception) {
            Repo.log("direct addresses: ${e.message}")
        }
        return found
    }

    class Check(val ok: Boolean, val text: String)

    /** فحص سريع لأسباب فشل الاكتشاف أو الإرسال المعتادة، ومعه اختبار اتصال بعنوان معيّن إن أُعطي. */
    suspend fun diagnose(context: Context, target: Pair<String, Int>?): List<Check> = withContext(Dispatchers.IO) {
        val list = mutableListOf<Check>()
        val addresses = localAddresses()
        list += Check(
            addresses.isNotEmpty(),
            if (addresses.isNotEmpty()) t("عنوان الجهاز على الشبكة: ", "This device's network address: ") + addresses.joinToString("  ")
            else t("لا يوجد عنوان شبكة محلية: اتصل بنفس Wi-Fi أو فعّل نقطة اتصال", "No local network address: join the same Wi-Fi or turn on a hotspot")
        )
        val wifi = try {
            val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
            val caps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
            caps != null && (caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET))
        } catch (e: Exception) {
            false
        }
        list += Check(
            wifi || addresses.isNotEmpty(),
            if (wifi) t("متصل بشبكة Wi-Fi", "Connected to Wi-Fi")
            else t("لا يظهر اتصال Wi-Fi (قد تكون نقطة اتصال، وهذا مقبول)", "No Wi-Fi connection shown (a hotspot is fine)")
        )
        val server = try {
            ServerSocket(0).use { it.localPort > 0 }
        } catch (e: Exception) {
            false
        }
        list += Check(server, if (server) t("يمكن فتح منفذ للاستقبال", "Can open a receiving port") else t("تعذر فتح منفذ للاستقبال", "Cannot open a receiving port"))
        val udp = try {
            DatagramSocket().use { it.broadcast = true }
            true
        } catch (e: Exception) {
            false
        }
        list += Check(udp, if (udp) t("البث للاكتشاف متاح", "Discovery broadcast is available") else t("البث للاكتشاف غير متاح", "Discovery broadcast is unavailable"))
        if (target != null) {
            val reach = try {
                Socket().use { it.connect(InetSocketAddress(target.first, target.second), 3_000) }
                true
            } catch (e: Exception) {
                false
            }
            list += Check(
                reach,
                if (reach) t("الوصول إلى ${target.first}:${target.second} ناجح", "Reached ${target.first}:${target.second}")
                else t("تعذر الوصول إلى ${target.first}:${target.second}: تأكد أن شاشة الاستقبال مفتوحة والجهازان على نفس الشبكة، وأن الشبكة لا تعزل الأجهزة عن بعضها", "Cannot reach ${target.first}:${target.second}: make sure the receive screen is open, both devices are on the same network, and the network does not isolate clients")
            )
        }
        list
    }

    private fun broadcastTargets(): List<InetAddress> {
        val list = mutableListOf<InetAddress>()
        try {
            for (network in NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()) {
                if (!network.isUp || network.isLoopback) continue
                for (address in network.interfaceAddresses) address.broadcast?.let { list += it }
            }
            list += InetAddress.getByName("255.255.255.255")
        } catch (e: Exception) {
            Repo.log("direct broadcast targets: ${e.message}")
        }
        return list.distinct()
    }

    private class Counting(input: InputStream, val onBytes: (Long) -> Unit) : FilterInputStream(input) {
        private var count = 0L

        override fun read(): Int {
            val b = super.read()
            if (b >= 0) onBytes(++count)
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = super.read(b, off, len)
            if (n > 0) {
                count += n
                onBytes(count)
            }
            return n
        }

        override fun close() {}
    }

    /** المستقبِل: يفتح منفذًا، يعلن عن نفسه، ويسأل المستخدم عن كل طلب وارد. */
    class Receiver(
        private val scope: CoroutineScope,
        private val decide: suspend (Offer) -> Boolean,
        private val progress: (Float) -> Unit
    ) {
        @Volatile
        var port = 0
        private var server: ServerSocket? = null
        private var job: Job? = null
        private var beacon: Job? = null
        @Volatile
        private var active: Socket? = null
        private var manager: NsdManager? = null
        private var registration: NsdManager.RegistrationListener? = null

        fun start(context: Context): Boolean {
            val socket = try {
                ServerSocket(0)
            } catch (e: IOException) {
                Repo.log("direct listen: ${e.message}")
                return false
            }
            server = socket
            port = socket.localPort
            announce(context, socket.localPort)
            beacon = scope.launch(Dispatchers.IO) {
                try {
                    DatagramSocket().use { udp ->
                        udp.broadcast = true
                        val payload = JSONObject().put("app", "osama-direct").put("name", deviceName()).put("port", socket.localPort)
                            .toString().toByteArray(Charsets.UTF_8)
                        while (isActive && !socket.isClosed) {
                            for (target in broadcastTargets()) {
                                try {
                                    udp.send(DatagramPacket(payload, payload.size, target, BEACON_PORT))
                                } catch (e: IOException) {
                                    // شبكة لا تقبل البث: نكمل بغيرها
                                }
                            }
                            kotlinx.coroutines.delay(1_500)
                        }
                    }
                } catch (e: Exception) {
                    Repo.log("direct beacon: ${e.message}")
                }
            }
            job = scope.launch(Dispatchers.IO) {
                while (isActive && !socket.isClosed) {
                    val client = try {
                        socket.accept()
                    } catch (e: IOException) {
                        break
                    }
                    active = client
                    try {
                        handle(client)
                    } catch (e: Exception) {
                        Repo.log("direct receive: ${e.message}")
                        toast(t("انقطع الاستقبال: ", "Receiving interrupted: ") + explainError(e.message ?: e.javaClass.simpleName, Repo.get("lang", "ar") == "ar"))
                    } finally {
                        progress(-1f)
                        active = null
                        runCatching { client.close() }
                    }
                }
            }
            return true
        }

        private fun announce(context: Context, port: Int) {
            val nsd = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
            val info = NsdServiceInfo()
            info.serviceName = "OSAMA " + deviceName()
            info.serviceType = SERVICE
            info.port = port
            val listener = object : NsdManager.RegistrationListener {
                override fun onRegistrationFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {
                    Repo.log("nsd register failed: $errorCode")
                }

                override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {}
                override fun onServiceRegistered(serviceInfo: NsdServiceInfo?) {}
                override fun onServiceUnregistered(serviceInfo: NsdServiceInfo?) {}
            }
            try {
                nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
                manager = nsd
                registration = listener
            } catch (e: Exception) {
                Repo.log("nsd register: ${e.message}")
            }
        }

        private suspend fun handle(client: Socket) {
            val address = client.inetAddress
            // الإرسال المباشر للشبكة المحلية فقط
            if (address == null || !(address.isSiteLocalAddress || address.isLinkLocalAddress || address.isLoopbackAddress)) return
            client.soTimeout = 20_000
            val input = DataInputStream(BufferedInputStream(client.getInputStream(), 65_536))
            val output = DataOutputStream(BufferedOutputStream(client.getOutputStream()))
            if (input.readUTF() != MAGIC) return
            val header = JSONObject(input.readUTF())
            val offer = Offer(
                header.optString("name").take(40).ifBlank { "?" },
                header.optInt("count").coerceIn(0, 100_000), header.optLong("bytes").coerceAtLeast(0L)
            )
            val accepted = withTimeoutOrNull(60_000) { decide(offer) } == true
            output.writeBoolean(accepted)
            output.flush()
            if (!accepted) return
            client.soTimeout = 120_000
            val counting = Counting(input) { done -> if (offer.bytes > 0) progress((done.toFloat() / offer.bytes).coerceIn(0f, 1f)) }
            progress(0f)
            val ok = Packages.importStream(counting)
            output.writeUTF(if (ok) "ok" else "fail")
            output.flush()
        }

        fun stop() {
            job?.cancel()
            beacon?.cancel()
            runCatching { active?.close() }
            runCatching { server?.close() }
            val nsd = manager
            val listener = registration
            if (nsd != null && listener != null) runCatching { nsd.unregisterService(listener) }
            manager = null
            registration = null
        }
    }

    /** يبحث عن الأجهزة التي فتحت شاشة الاستقبال. */
    class Finder(context: Context, private val onFound: (Peer) -> Unit, private val onLost: (String) -> Unit) {
        private val manager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
        private val main = Handler(Looper.getMainLooper())
        private val queue = ArrayDeque<NsdServiceInfo>()
        private var resolving = false
        private var listener: NsdManager.DiscoveryListener? = null

        @Volatile
        private var udp: DatagramSocket? = null

        private fun listenBeacons() {
            val thread = Thread {
                try {
                    val socket = DatagramSocket(null)
                    socket.reuseAddress = true
                    socket.bind(InetSocketAddress(BEACON_PORT))
                    socket.soTimeout = 2_000
                    udp = socket
                    val buffer = ByteArray(1_024)
                    while (!socket.isClosed) {
                        val packet = DatagramPacket(buffer, buffer.size)
                        try {
                            socket.receive(packet)
                        } catch (e: java.net.SocketTimeoutException) {
                            continue
                        }
                        val address = packet.address as? Inet4Address ?: continue
                        if (!address.isSiteLocalAddress) continue
                        val json = runCatching { JSONObject(String(packet.data, 0, packet.length, Charsets.UTF_8)) }.getOrNull() ?: continue
                        if (json.optString("app") != "osama-direct") continue
                        val port = json.optInt("port")
                        if (port !in 1..65535) continue
                        val name = "OSAMA " + json.optString("name").take(30).ifBlank { "Android" }
                        main.post { onFound(Peer(name, address.hostAddress ?: return@post, port)) }
                    }
                } catch (e: Exception) {
                    Repo.log("direct listen beacons: ${e.message}")
                }
            }
            thread.isDaemon = true
            thread.start()
        }

        fun start() {
            listenBeacons()
            val nsd = manager ?: return
            val discovery = object : NsdManager.DiscoveryListener {
                override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {
                    Repo.log("nsd discovery failed: $errorCode")
                }

                override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) {}
                override fun onDiscoveryStarted(serviceType: String?) {}
                override fun onDiscoveryStopped(serviceType: String?) {}

                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    synchronized(queue) { queue.add(serviceInfo) }
                    next()
                }

                override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                    val name = serviceInfo.serviceName.orEmpty()
                    main.post { onLost(name) }
                }
            }
            try {
                nsd.discoverServices(SERVICE, NsdManager.PROTOCOL_DNS_SD, discovery)
                listener = discovery
            } catch (e: Exception) {
                Repo.log("nsd discover: ${e.message}")
            }
        }

        // نظام أندرويد يحلّ عنوانًا واحدًا في كل مرة
        private fun next() {
            val nsd = manager ?: return
            val info = synchronized(this) {
                if (resolving) return
                val first = synchronized(queue) { queue.removeFirstOrNull() } ?: return
                resolving = true
                first
            }
            try {
                nsd.resolveService(info, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {
                        finished()
                    }

                    override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                        val host = serviceInfo.host?.takeIf { it is Inet4Address }?.hostAddress
                        val port = serviceInfo.port
                        val name = serviceInfo.serviceName.orEmpty()
                        if (host != null && port > 0) main.post { onFound(Peer(name, host, port)) }
                        finished()
                    }
                })
            } catch (e: Exception) {
                Repo.log("nsd resolve: ${e.message}")
                finished()
            }
        }

        private fun finished() {
            synchronized(this) { resolving = false }
            next()
        }

        fun stop() {
            runCatching { udp?.close() }
            udp = null
            val nsd = manager
            val discovery = listener
            if (nsd != null && discovery != null) runCatching { nsd.stopServiceDiscovery(discovery) }
            listener = null
        }
    }

    /** اتصال إرسال جارٍ، يمكن إلغاؤه بإغلاق المقبس. */
    class Outgoing {
        @Volatile
        var socket: Socket? = null

        fun cancel() {
            runCatching { socket?.close() }
        }
    }

    /** يرسل الفيديوهات إلى جهاز؛ يعيد null عند النجاح أو رسالة الخطأ. phase: waiting ثم sending ثم finishing. */
    suspend fun send(
        link: Outgoing, host: String, port: Int, videos: List<VideoEntity>,
        progress: (Float) -> Unit, phase: (String) -> Unit
    ): String? = withContext(Dispatchers.IO) {
        try {
            Socket().use { socket ->
                link.socket = socket
                socket.connect(InetSocketAddress(host, port), 8_000)
                socket.soTimeout = 100_000
                val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream(), 65_536))
                val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
                output.writeUTF(MAGIC)
                output.writeUTF(
                    JSONObject().put("name", deviceName()).put("count", videos.size).put("bytes", videos.sumOf { it.sizeBytes }).toString()
                )
                output.flush()
                phase("waiting")
                if (!input.readBoolean()) return@withContext t("رفض الجهاز الآخر الاستقبال", "The other device declined")
                phase("sending")
                socket.soTimeout = 1_800_000
                Packages.write(videos, output, progress)
                output.flush()
                phase("finishing")
                if (input.readUTF() == "ok") null else t("تعذر الاستيراد على الجهاز الآخر", "The other device could not import")
            }
        } catch (e: Exception) {
            Repo.log("direct send: ${e.message}")
            if (link.socket?.isClosed == true) t("أُلغي الإرسال", "Sending cancelled")
            else t("تعذر الاتصال أو انقطع: ", "Connection failed: ") + explainError(e.message ?: e.javaClass.simpleName, Repo.get("lang", "ar") == "ar")
        }
    }
}

/** هاتف كبير بنبض خفيف واسم الجهاز تحته؛ يُضغط عليه في شاشة الإرسال. */
@Composable
private fun PhoneTile(name: String, pulse: Boolean, onClick: (() -> Unit)?) {
    val transition = rememberInfiniteTransition(label = "pulse")
    val beat by transition.animateFloat(
        0.35f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "beat"
    )
    var modifier: Modifier = Modifier.width(104.dp)
    if (onClick != null) modifier = modifier.clip(MaterialTheme.shapes.large).clickable(onClick = onClick)
    Column(modifier.padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(76.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer)
                .let { if (pulse) it.alpha(beat) else it },
            Alignment.Center
        ) {
            Icon(Icons.Default.PhoneAndroid, null, Modifier.size(44.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Text(
            name, Modifier.padding(top = 6.dp), maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            style = MaterialTheme.typography.labelLarge
        )
    }
}

/** نتيجة فحص الاتصال مع الطريقة البديلة عند الفشل. */
@Composable
fun DirectCheckDialog(target: Pair<String, Int>?, onClose: () -> Unit) {
    val context = LocalContext.current
    var checks by remember { mutableStateOf<List<Direct.Check>?>(null) }
    LaunchedEffect(Unit) { checks = Direct.diagnose(context, target) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(t("اختبار الاتصال", "Connection test")) },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val list = checks
                if (list == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else {
                    list.forEach { c ->
                        Text(
                            (if (c.ok) "✓ " else "✗ ") + c.text, style = MaterialTheme.typography.bodyMedium,
                            color = if (c.ok) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error
                        )
                    }
                    Text(
                        t(
                            "إن لم ينجح الإرسال المباشر: في المكتبة حدّد الفيديوهات ثم «مشاركة» وأرسلها كملف حزمة عبر بلوتوث أو Quick Share، أو انسخ نسخة كاملة إلى مجلد ثم انقلها واستردّها من الإعدادات ‹ النسخ الاحتياطي.",
                            "If direct sending does not work: in the library select videos then “Share” and send them as a package file by Bluetooth or Quick Share, or create a full backup in a folder, move it, and restore it from Settings → Backup."
                        ),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline
                    )
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text(t("إغلاق", "Close")) } }
    )
}

/** شاشة الاستقبال: هاتفك باسمه ينبض وينتظر؛ ما عليك إلا إبقاؤها مفتوحة وقبول الطلب. */
@Composable
fun ReceiveDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    var progress by remember { mutableFloatStateOf(-1f) }
    var offer by remember { mutableStateOf<Direct.Offer?>(null) }
    var answer by remember { mutableStateOf<CompletableDeferred<Boolean>?>(null) }
    var port by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    val addresses = remember { Direct.localAddresses() }
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        val receiver = Direct.Receiver(
            scope,
            { incoming ->
                val pending = CompletableDeferred<Boolean>()
                offer = incoming
                answer = pending
                try {
                    pending.await()
                } finally {
                    offer = null
                    answer = null
                }
            },
            { progress = it }
        )
        if (receiver.start(context)) port = receiver.port else failed = true
        onDispose {
            receiver.stop()
            view.keepScreenOn = false
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(t("استقبال من جهاز آخر", "Receive from another device")) },
        text = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (failed) Text(t("تعذر فتح الاستقبال على هذا الجهاز", "Could not start receiving on this device"), color = MaterialTheme.colorScheme.error)
                else {
                    PhoneTile(Direct.deviceName(), pulse = progress < 0f, onClick = null)
                    if (progress >= 0f) {
                        Text(t("جارٍ الاستقبال…", "Receiving…"), style = MaterialTheme.typography.bodyMedium)
                        LinearProgressIndicator({ progress }, Modifier.fillMaxWidth())
                    } else Text(
                        t("بانتظار الإرسال… افتح «إرسال مباشر» على الجهاز الآخر واضغط على هذا الهاتف.", "Waiting… open “Send directly” on the other device and tap this phone."),
                        style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center
                    )
                    Text(
                        t("الجهازان على نفس شبكة Wi-Fi أو نقطة اتصال، وأبقِ هذه الشاشة مفتوحة.", "Both devices on the same Wi-Fi or hotspot; keep this screen open."),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline, textAlign = TextAlign.Center
                    )
                    if (addresses.isNotEmpty() && port > 0) Text(
                        t("العنوان اليدوي: ", "Manual address: ") + addresses.joinToString("  ") { "$it:$port" },
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline
                    )
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text(t("إغلاق", "Close")) } },
        dismissButton = { TextButton({ checking = true }) { Text(t("اختبار الاتصال", "Connection test")) } }
    )
    if (checking) DirectCheckDialog(null) { checking = false }
    val incoming = offer
    if (incoming != null) AlertDialog(
        onDismissRequest = { answer?.complete(false) },
        title = { Text(t("طلب إرسال", "Incoming transfer")) },
        text = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                PhoneTile(incoming.sender, pulse = false, onClick = null)
                Text(
                    t(
                        "يريد إرسال ${incoming.count} ملف (${fmtBytes(incoming.bytes)}) إلى مكتبتك. هل تقبل؟",
                        "wants to send ${incoming.count} files (${fmtBytes(incoming.bytes)}) to your library. Accept?"
                    ),
                    textAlign = TextAlign.Center
                )
            }
        },
        confirmButton = { TextButton({ answer?.complete(true) }) { Text(t("قبول", "Accept")) } },
        dismissButton = { TextButton({ answer?.complete(false) }) { Text(t("رفض", "Decline")) } }
    )
}

/** شاشة الإرسال المباشر: الهواتف القريبة تظهر كأيقونات بأسمائها، اضغط على الهاتف فيبدأ الإرسال. */
@Composable
fun SendDirectDialog(videos: List<VideoEntity>, onClose: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val peers = remember { mutableStateListOf<Direct.Peer>() }
    val link = remember { Direct.Outgoing() }
    var manual by remember { mutableStateOf("") }
    var showManual by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var phase by remember { mutableStateOf("") }
    var target by remember { mutableStateOf("") }
    var progress by remember { mutableFloatStateOf(0f) }
    var result by remember { mutableStateOf<String?>(null) }
    var success by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        val finder = Direct.Finder(
            context,
            { peer ->
                peers.removeAll { it.host == peer.host && it.port == peer.port || it.name == peer.name }
                peers.add(peer)
            },
            { name -> peers.removeAll { it.name == name } }
        )
        finder.start()
        onDispose {
            finder.stop()
            link.cancel()
            view.keepScreenOn = false
        }
    }
    fun go(name: String, host: String, port: Int) {
        busy = true
        result = null
        success = false
        progress = 0f
        phase = "waiting"
        target = name
        view.keepScreenOn = true
        scope.launch {
            val error = Direct.send(link, host, port, videos, { progress = it }, { phase = it })
            busy = false
            view.keepScreenOn = false
            success = error == null
            result = error ?: t("تم الإرسال، واستوردها الجهاز الآخر في مكتبته", "Sent; the other device imported them into its library")
        }
    }
    val manualTarget = parseHostPort(manual)
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text(t("إرسال مباشر", "Send directly")) },
        text = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${videos.size} " + t("ملف • ", "files • ") + fmtBytes(videos.sumOf { it.sizeBytes }), style = MaterialTheme.typography.bodyMedium)
                if (busy) {
                    PhoneTile(target, pulse = true, onClick = null)
                    Text(
                        when (phase) {
                            "waiting" -> t("بانتظار موافقة الجهاز الآخر…", "Waiting for the other device to accept…")
                            "finishing" -> t("يستورد الجهاز الآخر الملفات…", "The other device is importing…")
                            else -> t("جارٍ الإرسال…", "Sending…")
                        },
                        style = MaterialTheme.typography.bodyMedium
                    )
                    LinearProgressIndicator({ progress }, Modifier.fillMaxWidth())
                } else if (success) {
                    PhoneTile(target, pulse = false, onClick = null)
                    Text(result.orEmpty(), color = MaterialTheme.colorScheme.primary, textAlign = TextAlign.Center)
                } else {
                    if (peers.isEmpty()) {
                        PhoneTile(t("أبحث عن هواتف قريبة…", "Looking for nearby phones…"), pulse = true, onClick = null)
                        Text(
                            t(
                                "على الجهاز الآخر: المكتبة ← ⋮ ← استقبال من جهاز آخر، وبنفس شبكة Wi-Fi أو نقطة اتصال.",
                                "On the other device: Library → ⋮ → Receive from another device, on the same Wi-Fi or hotspot."
                            ),
                            style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.outline
                        )
                    } else {
                        Text(t("اضغط على الهاتف الذي تريد الإرسال إليه", "Tap the phone to send to"), style = MaterialTheme.typography.bodySmall)
                        Row(Modifier.horizontalScroll(rememberScrollState())) {
                            peers.toList().forEach { peer ->
                                PhoneTile(peer.name.removePrefix("OSAMA "), pulse = false) { go(peer.name.removePrefix("OSAMA "), peer.host, peer.port) }
                            }
                        }
                    }
                    result?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center) }
                    TextButton({ showManual = !showManual }) { Text(t("لا يظهر الهاتف؟ أدخل عنوانه يدويًا", "Phone not showing? Enter its address")) }
                    if (showManual) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            manual, { manual = it }, Modifier.weight(1f), singleLine = true,
                            label = { Text(t("عنوان يدوي", "Manual address")) }, placeholder = { Text("192.168.1.5:41234") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
                        )
                        TextButton({ manualTarget?.let { go(it.first, it.first, it.second) } }, enabled = manualTarget != null) { Text(t("إرسال", "Send")) }
                    }
                }
            }
        },
        confirmButton = {
            if (busy) TextButton({ link.cancel() }) { Text(t("إلغاء الإرسال", "Cancel sending")) }
            else TextButton(onClose) { Text(if (success) t("تم", "Done") else t("إغلاق", "Close")) }
        },
        dismissButton = { if (!busy && !success) TextButton({ checking = true }) { Text(t("اختبار الاتصال", "Connection test")) } }
    )
    if (checking) DirectCheckDialog(manualTarget) { checking = false }
}
