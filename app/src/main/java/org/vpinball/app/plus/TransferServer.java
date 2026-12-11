package org.vpinball.app.plus;

import android.content.Context;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.Locale;

/**
 * Wi-Fi file transfer: a tiny web page for sending tables, ROMs and media from a computer.
 * The original app's web-server switch did nothing (the engine's start/stop calls are commented out),
 * so this replaces it. Every URL carries a random code shown on the phone, so only someone who can see
 * the screen can upload.
 */
public final class TransferServer {
    public interface Events { void uploaded(String name, String where, long bytes); }

    private final Context ctx;
    private final Events events;
    private ServerSocket server;
    private volatile boolean running;
    public final String code;
    public int port;

    public TransferServer(Context c, Events e) {
        ctx = c.getApplicationContext();
        events = e;
        String abc = "abcdefghjkmnpqrstuvwxyz23456789";
        SecureRandom r = new SecureRandom();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 6; i++) sb.append(abc.charAt(r.nextInt(abc.length())));
        code = sb.toString();
    }

    public boolean start() {
        for (int p = 8080; p < 8090; p++) {
            try {
                ServerSocket s = new ServerSocket();
                s.setReuseAddress(true);
                s.bind(new java.net.InetSocketAddress(p));
                server = s;
                port = p;
                break;
            } catch (IOException ignored) {}
        }
        if (server == null) return false;
        running = true;
        Thread t = new Thread(new Runnable() { public void run() { loop(); } }, "Transfer");
        t.setDaemon(true);
        t.start();
        return true;
    }

    public void stop() {
        running = false;
        try { if (server != null) server.close(); } catch (Exception ignored) {}
    }

    public static String ip() {
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses()))
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) return a.getHostAddress();
            }
        } catch (Exception ignored) {}
        return null;
    }

    public String url() {
        String ip = ip();
        return ip == null ? null : "http://" + ip + ":" + port + "/" + code + "/";
    }

    private void loop() {
        while (running) {
            try {
                final Socket s = server.accept();
                Thread t = new Thread(new Runnable() { public void run() { handle(s); } }, "TransferClient");
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                if (!running) return;
            }
        }
    }

    private void handle(Socket s) {
        try {
            s.setSoTimeout(60000);
            InputStream in = new BufferedInputStream(s.getInputStream(), 1 << 16);
            OutputStream out = s.getOutputStream();
            String head = readHead(in);
            if (head == null) { s.close(); return; }
            String[] lines = head.split("\r\n");
            String[] rl = lines[0].split(" ");
            if (rl.length < 2) { s.close(); return; }
            String method = rl[0], target = rl[1];
            long len = 0;
            for (String l : lines) if (l.toLowerCase(Locale.US).startsWith("content-length:")) len = Long.parseLong(l.substring(15).trim());
            String path = target, query = "";
            int q = target.indexOf('?');
            if (q >= 0) { path = target.substring(0, q); query = target.substring(q + 1); }
            String prefix = "/" + code;
            if (!path.startsWith(prefix)) { send(out, 403, "text/plain", "Open the address shown on the device, including its code.".getBytes("UTF-8")); s.close(); return; }
            path = path.substring(prefix.length());
            if (path.length() == 0) {
                String h = "HTTP/1.1 302 Found\r\nLocation: " + prefix + "/\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";
                out.write(h.getBytes("ISO-8859-1")); out.flush(); s.close(); return;
            }
            if (method.equals("GET") && (path.equals("/") || path.equals(""))) send(out, 200, "text/html; charset=utf-8", page().getBytes("UTF-8"));
            else if (method.equals("GET") && path.equals("/list")) send(out, 200, "application/json", list().getBytes("UTF-8"));
            else if (method.equals("POST") && path.equals("/upload")) {
                String name = param(query, "name"), dest = param(query, "dest");
                String res = upload(in, len, name, dest);
                send(out, res.startsWith("{\"ok\":true") ? 200 : 400, "application/json", res.getBytes("UTF-8"));
            } else send(out, 404, "text/plain", "Not found".getBytes("UTF-8"));
            s.close();
        } catch (Exception e) {
            try { s.close(); } catch (Exception ignored) {}
        }
    }

    static String readHead(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c, state = 0;
        while ((c = in.read()) >= 0) {
            b.write(c);
            if (b.size() > 16384) return null;
            state = (c == '\r' && (state == 0 || state == 2)) ? state + 1 : (c == '\n' && (state == 1 || state == 3)) ? state + 1 : 0;
            if (state == 4) return b.toString("ISO-8859-1");
        }
        return null;
    }

    static String param(String q, String k) {
        for (String p : q.split("&")) {
            int e = p.indexOf('=');
            if (e > 0 && p.substring(0, e).equals(k)) try { return URLDecoder.decode(p.substring(e + 1), "UTF-8"); } catch (Exception ignored) {}
        }
        return "";
    }

    static void send(OutputStream out, int code, String type, byte[] body) throws IOException {
        String status = code == 200 ? "OK" : code == 403 ? "Forbidden" : code == 404 ? "Not Found" : "Bad Request";
        String h = "HTTP/1.1 " + code + " " + status + "\r\nContent-Type: " + type + "\r\nContent-Length: " + body.length +
                "\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n";
        out.write(h.getBytes("ISO-8859-1"));
        out.write(body);
        out.flush();
    }

    /** Picks the folder a file belongs in. */
    File destFor(String name, String dest) {
        File root = Vpx.root(ctx), tables = Vpx.tablesDir(ctx);
        File pm = Vpx.activePinmame(ctx);
        String lower = name.toLowerCase(Locale.US);
        int dot = lower.lastIndexOf('.');
        String ext = dot >= 0 ? lower.substring(dot) : "";
        String base = dot >= 0 ? name.substring(0, dot) : name;
        if (dest == null || dest.length() == 0 || dest.equals("auto")) {
            if (ext.equals(".zip") && base.matches("[A-Za-z0-9_\\-]{2,16}")) dest = "roms";
            else if (ext.equals(".crz") || ext.equals(".crom") || ext.equals(".pal") || ext.equals(".vni") || ext.equals(".cr2")) dest = "altcolor";
            else if (ext.equals(".nv")) dest = "nvram";
            else if (ext.equals(".mp3") || ext.equals(".ogg") || ext.equals(".wav")) dest = "music";
            else dest = "tables";
        }
        if (dest.equals("roms")) return new File(pm, "roms");
        if (dest.equals("altcolor")) return new File(new File(pm, "altcolor"), base);
        if (dest.equals("altsound")) return new File(pm, "altsound");
        if (dest.equals("nvram")) return new File(pm, "nvram");
        if (dest.equals("music")) return new File(root, "music");
        return tables;
    }

    String upload(InputStream in, long len, String name, String dest) {
        name = name.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).trim();
        if (name.length() == 0 || name.startsWith(".") || name.contains("..")) return "{\"ok\":false,\"error\":\"Bad file name\"}";
        if (len <= 0) return "{\"ok\":false,\"error\":\"Empty file\"}";
        File dir = destFor(name, dest);
        if (dir == null) return "{\"ok\":false,\"error\":\"Choose a VPX folder on the device first\"}";
        dir.mkdirs();
        File part = new File(dir, name + ".part");
        File fin = new File(dir, name);
        try {
            OutputStream o = new FileOutputStream(part);
            byte[] buf = new byte[1 << 16];
            long left = len;
            while (left > 0) {
                int k = in.read(buf, 0, (int) Math.min(buf.length, left));
                if (k < 0) break;
                o.write(buf, 0, k);
                left -= k;
            }
            o.close();
            if (left > 0) { part.delete(); return "{\"ok\":false,\"error\":\"Upload interrupted\"}"; }
            if (fin.exists()) fin.delete();
            if (!part.renameTo(fin)) return "{\"ok\":false,\"error\":\"Could not save\"}";
            if ((dest == null || dest.length() == 0 || dest.equals("auto")) && Importer.classify(fin) == Importer.PACK) {
                Importer.Result r = Importer.importFile(fin, Inbox.dest(ctx), true);
                if (events != null) events.uploaded(name, Vpx.tablesDir(ctx).getAbsolutePath(), len);
                return "{\"ok\":true,\"path\":" + js(r.summary() + " (unpacked)") + "}";
            }
            if (events != null) events.uploaded(name, fin.getParentFile().getAbsolutePath(), len);
            return "{\"ok\":true,\"path\":" + js(fin.getAbsolutePath()) + "}";
        } catch (Exception e) {
            part.delete();
            return "{\"ok\":false,\"error\":" + js(String.valueOf(e.getMessage())) + "}";
        }
    }

    String list() {
        StringBuilder sb = new StringBuilder("{\"tables\":[");
        boolean first = true;
        for (Vpx.Table t : Vpx.listTables(ctx)) {
            if (!first) sb.append(',');
            first = false;
            sb.append("{\"name\":").append(js(t.base)).append(",\"size\":").append(t.vpx.length()).append('}');
        }
        sb.append("],\"roms\":[");
        first = true;
        for (String r : DmdColors.installedRoms(ctx)) {
            if (!first) sb.append(',');
            first = false;
            sb.append(js(r));
        }
        File root = Vpx.root(ctx);
        sb.append("],\"free\":").append(root == null ? 0 : root.getUsableSpace()).append('}');
        return sb.toString();
    }

    static String js(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            if (c == '"' || c == '\\') sb.append('\\').append(c);
            else if (c < 0x20) sb.append(String.format(Locale.US, "\\u%04x", (int) c));
            else sb.append(c);
        }
        return sb.append('"').toString();
    }

    static String page() {
        return "<!DOCTYPE html><html lang=en><head><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>"
            + "<title>Send to Visual Pinball</title><style>"
            + "body{margin:0;background:#0d0a08;color:#f3ece4;font:16px/1.5 system-ui,sans-serif}main{max-width:820px;margin:0 auto;padding:28px 18px}"
            + "h1{font-size:32px;margin:0 0 4px}p{color:#b3a597;margin:4px 0 16px}"
            + "#drop{border:2px dashed #5a4636;border-radius:16px;padding:36px 18px;text-align:center;background:#17120e;cursor:pointer}"
            + "#drop.on{border-color:#ff7a3d;background:#221811}#drop b{font-size:20px;display:block;margin-bottom:6px}"
            + "select,button{font:inherit;color:inherit;background:#211a14;border:1px solid #31271f;border-radius:10px;padding:10px 14px;min-height:44px}"
            + ".row{display:flex;gap:10px;flex-wrap:wrap;align-items:center;margin:14px 0}"
            + ".item{background:#17120e;border:1px solid #31271f;border-radius:12px;padding:10px 14px;margin:8px 0}"
            + ".bar{height:6px;background:#31271f;border-radius:3px;margin-top:8px;overflow:hidden}.bar i{display:block;height:100%;width:0;background:#ff7a3d}"
            + ".ok{color:#7bd88f}.err{color:#ff6b5e}h2{font-size:20px;margin:28px 0 8px}ul{padding-left:20px;color:#b3a597}small{color:#7d7064}"
            + "</style></head><body><main><h1>Send to Visual Pinball</h1>"
            + "<p>Drop tables, backglasses, ROMs and color files. They go to the right folder automatically.</p>"
            + "<div id=drop tabindex=0><b>Drop files here</b>or tap to choose<input id=f type=file multiple hidden></div>"
            + "<div class=row><label for=d>Put files in</label><select id=d><option value=auto>The right place (automatic)</option>"
            + "<option value=tables>tables (tables, backglasses, images, .ini)</option><option value=roms>pinmame/roms (ROM .zip)</option>"
            + "<option value=altcolor>pinmame/altcolor (Serum, VNI)</option><option value=altsound>pinmame/altsound</option>"
            + "<option value=nvram>pinmame/nvram</option><option value=music>music</option></select></div>"
            + "<div id=q></div><h2>On the device</h2><div id=lib><small>Loading…</small></div></main><script>"
            + "const $=s=>document.querySelector(s),q=$('#q'),drop=$('#drop'),inp=$('#f');"
            + "const esc=s=>String(s).replace(/[&<>\"']/g,c=>'&#'+c.charCodeAt(0)+';');"
            + "const mb=n=>(n/1048576).toFixed(n>1e8?0:1)+' MB';"
            + "drop.onclick=()=>inp.click();drop.onkeydown=e=>{if(e.key==='Enter'||e.key===' ')inp.click()};"
            + "inp.onchange=()=>send([...inp.files]);"
            + "['dragenter','dragover'].forEach(t=>drop.addEventListener(t,e=>{e.preventDefault();drop.classList.add('on')}));"
            + "['dragleave','drop'].forEach(t=>drop.addEventListener(t,e=>{e.preventDefault();drop.classList.remove('on')}));"
            + "drop.addEventListener('drop',e=>send([...e.dataTransfer.files]));"
            + "let chain=Promise.resolve();"
            + "function send(files){files.forEach(f=>{const el=document.createElement('div');el.className='item';"
            + "el.innerHTML='<b>'+esc(f.name)+'</b> <small>'+mb(f.size)+'</small><div class=bar><i></i></div><small class=st>Waiting…</small>';q.prepend(el);"
            + "chain=chain.then(()=>up(f,el))})}"
            + "function up(f,el){return new Promise(res=>{const x=new XMLHttpRequest();"
            + "x.open('POST','upload?dest='+$('#d').value+'&name='+encodeURIComponent(f.name));"
            + "x.upload.onprogress=e=>{el.querySelector('i').style.width=(e.loaded/e.total*100)+'%';el.querySelector('.st').textContent=Math.round(e.loaded/e.total*100)+'%'};"
            + "x.onload=()=>{let r={};try{r=JSON.parse(x.responseText)}catch(e){}const st=el.querySelector('.st');"
            + "if(r.ok){st.className='st ok';st.textContent='Saved to '+r.path;el.querySelector('i').style.width='100%'}else{st.className='st err';st.textContent=r.error||'Failed'}lib();res()};"
            + "x.onerror=()=>{const st=el.querySelector('.st');st.className='st err';st.textContent='Connection lost. Is the Transfer tab still open on the device?';res()};x.send(f)})}"
            + "function lib(){fetch('list').then(r=>r.json()).then(d=>{$('#lib').innerHTML='<p>'+d.tables.length+' tables, '+d.roms.length+' ROMs, '+mb(d.free)+' free</p>'"
            + "+'<ul>'+d.tables.map(t=>'<li>'+esc(t.name)+' <small>'+mb(t.size)+'</small></li>').join('')+'</ul>'"
            + "+(d.roms.length?'<p>ROMs: '+d.roms.map(esc).join(', ')+'</p>':'')}).catch(()=>{$('#lib').innerHTML='<small>Device not reachable.</small>'})}lib();"
            + "</script></body></html>";
    }
}
