package com.sonytv.ime

import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 极轻量局域网 HTTP 服务（零外部依赖），用于手机扫码跨屏输入。
 * 支持：实时文本上屏、粘贴长链接、手机键盘语音转文字上屏、退格、清空、回车/搜索、收起键盘。
 */
class LanHttpServer(
    val port: Int = DEFAULT_PORT,
    private val onCommitText: (String) -> Unit,
    private val onAction: (String) -> Unit
) {
    companion object {
        const val DEFAULT_PORT = 18888
    }

    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private val executor = Executors.newCachedThreadPool()

    fun start() {
        if (!running.compareAndSet(false, true)) return
        executor.execute {
            try {
                val ss = ServerSocket(port)
                ss.reuseAddress = true
                serverSocket = ss
                while (running.get()) {
                    val client = try {
                        ss.accept()
                    } catch (_: Exception) {
                        break
                    }
                    executor.execute { handleClient(client) }
                }
            } catch (_: Exception) {
                running.set(false)
            }
        }
    }

    fun stop() {
        running.set(false)
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 5000
            val reader = BufferedReader(InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8))
            val out = s.getOutputStream()

            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0]
            val path = parts[1]

            var contentLength = 0
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                if (line.lowercase().startsWith("content-length:")) {
                    contentLength = line.substringAfter(":").trim().toIntOrNull() ?: 0
                }
            }

            if (method == "GET" && (path == "/" || path.startsWith("/?"))) {
                sendResponse(out, 200, "text/html; charset=utf-8", MOBILE_WEB_HTML)
                return
            }

            if (method == "POST") {
                val buf = CharArray(contentLength.coerceAtMost(65536))
                var total = 0
                while (total < buf.size) {
                    val n = reader.read(buf, total, buf.size - total)
                    if (n <= 0) break
                    total += n
                }
                val body = String(buf, 0, total)
                val params = parseForm(body)

                when (path) {
                    "/api/text" -> {
                        val text = params["text"] ?: ""
                        if (text.isNotEmpty()) {
                            onCommitText(text)
                        }
                        sendResponse(out, 200, "application/json; charset=utf-8", """{"ok":true}""")
                    }
                    "/api/action" -> {
                        val act = params["action"] ?: ""
                        if (act.isNotEmpty()) {
                            onAction(act)
                        }
                        sendResponse(out, 200, "application/json; charset=utf-8", """{"ok":true}""")
                    }
                    else -> sendResponse(out, 404, "text/plain; charset=utf-8", "Not Found")
                }
                return
            }

            sendResponse(out, 404, "text/plain; charset=utf-8", "Not Found")
        }
    }

    private fun parseForm(body: String): Map<String, String> {
        val map = mutableMapOf<String, String>()
        if (body.isBlank()) return map
        for (pair in body.split("&")) {
            val idx = pair.indexOf('=')
            if (idx > 0) {
                val k = URLDecoder.decode(pair.substring(0, idx), "UTF-8")
                val v = URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                map[k] = v
            }
        }
        return map
    }

    private fun sendResponse(out: OutputStream, status: Int, contentType: String, body: String) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        val statusText = if (status == 200) "OK" else "Not Found"
        val header = buildString {
            append("HTTP/1.1 $status $statusText\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(header.toByteArray(StandardCharsets.UTF_8))
        out.write(bytes)
        out.flush()
    }
}

private const val MOBILE_WEB_HTML = """<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no">
<title>电视跨屏输入</title>
<style>
  * { box-sizing: border-box; }
  body {
    margin: 0; padding: 20px;
    font-family: -apple-system, BlinkMacSystemFont, "PingFang SC", "Helvetica Neue", sans-serif;
    background: #0f172a; color: #f8fafc;
  }
  .card {
    max-width: 520px; margin: 0 auto;
    background: #1e293b; border-radius: 16px; padding: 20px;
    box-shadow: 0 10px 30px rgba(0,0,0,0.35);
  }
  h2 { margin: 0 0 6px; font-size: 20px; }
  .sub { color: #94a3b8; font-size: 13px; margin-bottom: 16px; }
  textarea {
    width: 100%; height: 120px; padding: 14px; font-size: 17px;
    border-radius: 12px; border: 1px solid #334155;
    background: #0f172a; color: #fff; outline: none; resize: none;
  }
  textarea:focus { border-color: #3b82f6; }
  .row { display: flex; gap: 10px; margin-top: 12px; }
  button {
    flex: 1; padding: 13px 10px; font-size: 16px; font-weight: 600;
    border: none; border-radius: 12px; cursor: pointer;
    color: #fff; background: #334155;
  }
  button.primary { background: #2563eb; }
  button.success { background: #059669; }
  button.danger { background: #dc2626; }
  button:active { opacity: 0.85; transform: scale(0.98); }
  #toast {
    margin-top: 14px; min-height: 22px; text-align: center;
    font-size: 14px; color: #38bdf8;
  }
</style>
</head>
<body>
  <div class="card">
    <h2 id="title">📺 电视跨屏输入</h2>
    <div class="sub" id="sub">支持手机打字、粘贴长网址，或直接点击手机键盘语音输入</div>
    <textarea id="input" placeholder="在这里输入或语音说话，点击发送到电视..." autofocus></textarea>
    <div class="row">
      <button class="primary" id="btnSend" onclick="sendText(false)">发送到电视</button>
      <button class="success" id="btnSendGo" onclick="sendText(true)">发送并搜索</button>
    </div>
    <div class="row">
      <button id="btnBs" onclick="sendAction('backspace')">⌫ 退格</button>
      <button id="btnEnter" onclick="sendAction('enter')">⏎ 回车/搜索</button>
      <button class="danger" id="btnClear" onclick="sendAction('clear')">清空电视框</button>
    </div>
    <div class="row">
      <button id="btnHide" onclick="sendAction('hide')">收起电视键盘</button>
    </div>
    <div id="toast"></div>
  </div>
<script>
  const isZh = (navigator.language || '').toLowerCase().startsWith('zh');
  const i18n = isZh ? {
    docTitle: '电视跨屏输入', title: '📺 电视跨屏输入',
    sub: '支持手机打字、粘贴长网址，或直接点击手机键盘语音输入',
    placeholder: '在这里输入或语音说话，点击发送到电视...',
    send: '发送到电视', sendGo: '发送并搜索', bs: '⌫ 退格', enter: '⏎ 回车/搜索',
    clear: '清空电视框', hide: '收起电视键盘',
    empty: '请先输入内容', sent: '已发送到电视', sentGo: '已发送并触发搜索',
    ok: '指令已发送', fail: '发送失败，请确认与电视在同一局域网'
  } : {
    docTitle: 'SonyTV Remote Input', title: '📺 TV Remote Input',
    sub: 'Type, paste long URLs, or dictate using your phone keyboard',
    placeholder: 'Type or dictate here, then tap Send to TV...',
    send: 'Send to TV', sendGo: 'Send & Search', bs: '⌫ Backspace', enter: '⏎ Enter',
    clear: 'Clear TV Box', hide: 'Hide TV Keyboard',
    empty: 'Please enter text first', sent: 'Sent to TV', sentGo: 'Sent & submitted',
    ok: 'Action sent', fail: 'Failed. Make sure phone and TV are on the same Wi-Fi'
  };
  document.title = i18n.docTitle;
  document.getElementById('title').textContent = i18n.title;
  document.getElementById('sub').textContent = i18n.sub;
  const input = document.getElementById('input');
  input.placeholder = i18n.placeholder;
  document.getElementById('btnSend').textContent = i18n.send;
  document.getElementById('btnSendGo').textContent = i18n.sendGo;
  document.getElementById('btnBs').textContent = i18n.bs;
  document.getElementById('btnEnter').textContent = i18n.enter;
  document.getElementById('btnClear').textContent = i18n.clear;
  document.getElementById('btnHide').textContent = i18n.hide;
  const toast = document.getElementById('toast');
  function tip(msg) {
    toast.textContent = msg;
    setTimeout(() => { if (toast.textContent === msg) toast.textContent = ''; }, 2000);
  }
  async function post(url, data) {
    const body = Object.entries(data).map(([k,v]) => encodeURIComponent(k)+'='+encodeURIComponent(v)).join('&');
    const res = await fetch(url, {
      method: 'POST',
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      body
    });
    return res.ok;
  }
  async function sendText(withEnter) {
    const text = input.value;
    if (!text) { tip(i18n.empty); return; }
    try {
      await post('/api/text', { text });
      if (withEnter) await post('/api/action', { action: 'enter' });
      input.value = '';
      tip(withEnter ? i18n.sentGo : i18n.sent);
    } catch (e) { tip(i18n.fail); }
  }
  async function sendAction(action) {
    try {
      await post('/api/action', { action });
      tip(i18n.ok);
    } catch (e) { tip(i18n.fail); }
  }
</script>
</body>
</html>
"""
