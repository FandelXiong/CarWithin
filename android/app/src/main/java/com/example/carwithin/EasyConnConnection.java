package com.example.carwithin;

import android.os.Build;
import android.util.Base64;
import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.List;
import java.util.TimeZone;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import javax.crypto.Cipher;

/** EasyConn/PXC session captured from the Voge 500AC (Gemini, channel 34803). */
final class EasyConnConnection implements AutoCloseable {
    static final String PROTOCOL_PACKAGE = "net.easyconn.carman.neutral";
    private static final String CHANNEL = "34803";
    private static final int INITIAL_EMPTY_FRAMES = 3;

    record CaptureConfiguration(int width, int height, int fps, int encoder, byte extension) {}

    private final android.content.Context context;
    private final P2pController.Route route;
    private final StreamProfile profile;
    private final MirrorSession.Listener listener;
    private final List<Closeable> resources = new CopyOnWriteArrayList<>();
    private final ExecutorService threads = Executors.newCachedThreadPool();
    private final CountDownLatch identified = new CountDownLatch(1);
    private final CountDownLatch configured = new CountDownLatch(1);
    private final CountDownLatch mediaStarted = new CountDownLatch(1);
    private final CountDownLatch videoArrived = new CountDownLatch(1);
    private final Semaphore frameRequests = new Semaphore(0);
    private volatile boolean closed;
    private volatile IOException failure;
    private volatile Socket dataControl;
    private volatile Socket video;
    private volatile String pendingSn;
    private KeyPair keys;
    private String phoneId;
    private String instrumentIdentity;
    private byte[] signedIdentity;
    private int mediaWidth;
    private int mediaHeight;

    EasyConnConnection(android.content.Context context, P2pController.Route route,
                       StreamProfile profile, MirrorSession.Listener listener) {
        this.context = context;
        this.route = route;
        this.profile = profile;
        this.listener = listener;
    }

    void start() throws Exception {
        loadIdentity();
        for (int port : new int[]{10922, 10921, 10920}) {
            ServerSocket server = track(new ServerSocket());
            server.setReuseAddress(true);
            try {
                server.bind(new InetSocketAddress(route.local(), port));
            } catch (BindException e) {
                throw new IOException("500AC TCP " + port + " 被占用，请退出官方 App 投屏后重试", e);
            }
            threads.execute(() -> accept(server, port));
        }
        listener.stats("500AC Wi-Fi 已连接 · 正在协商 EasyConn 投屏");
        try (Socket socket = outbound(10930)) {
            String body = new JSONObject().put("phoneType", "Android")
                    .put("packageName", PROTOCOL_PACKAGE).toString();
            socket.getOutputStream().write(TailingProtocol.message(0x70000010, body));
            socket.getOutputStream().flush();
            TailingProtocol.Message reply = TailingProtocol.read(socket.getInputStream(), true);
            if (reply.command() != 0x70000011 || !json(reply).optBoolean("status")) {
                throw new IOException("500AC 仪表未接受 EasyConn 投屏请求");
            }
        }
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (!closed && failure == null && (identified.getCount() != 0 || configured.getCount() != 0
                || mediaStarted.getCount() != 0 || videoArrived.getCount() != 0)) {
            if (System.nanoTime() >= deadline) {
                throw new SocketTimeoutException("500AC 会话未就绪，请让仪表停在投屏页面并退出官方 App 后重试");
            }
            Thread.sleep(50);
        }
        check();
        if (mediaWidth != profile.width() || mediaHeight != profile.height()) {
            throw new IOException("500AC 实际媒体尺寸为 " + mediaWidth + "×" + mediaHeight
                    + "，当前实验配置为 " + profile.width() + "×" + profile.height());
        }
        listener.log("500AC EasyConn 会话已就绪：800×480 H.264，等待逐帧反馈");
    }

    private void loadIdentity() throws Exception {
        synchronized (EasyConnConnection.class) {
            android.content.SharedPreferences prefs = context.getSharedPreferences("easyconn_identity", android.content.Context.MODE_PRIVATE);
            String pub = prefs.getString("public", null);
            String priv = prefs.getString("private", null);
            if (pub != null && priv != null) {
                KeyFactory factory = KeyFactory.getInstance("RSA");
                keys = new KeyPair(factory.generatePublic(new X509EncodedKeySpec(Base64.decode(pub, Base64.NO_WRAP))),
                        factory.generatePrivate(new PKCS8EncodedKeySpec(Base64.decode(priv, Base64.NO_WRAP))));
            } else {
                KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
                generator.initialize(1024);
                keys = generator.generateKeyPair();
            }
            phoneId = prefs.getString("phone_id", null);
            if (phoneId == null) phoneId = UUID.randomUUID().toString();
            if (!prefs.edit().putString("public", Base64.encodeToString(keys.getPublic().getEncoded(), Base64.NO_WRAP))
                    .putString("private", Base64.encodeToString(keys.getPrivate().getEncoded(), Base64.NO_WRAP))
                    .putString("phone_id", phoneId).commit()) {
                throw new IOException("无法保存 500AC 本机身份");
            }
        }
    }

    private Socket outbound(int port) throws IOException {
        Socket socket = track(new Socket());
        if (route.network() != null) {
            try {
                route.network().bindSocket(socket);
            } catch (SocketException e) {
                throw new IOException("车机 Wi-Fi 被系统降为后台网络，无法绑定（" + e.getMessage()
                        + "）。请在系统 Wi-Fi 中对 500AC 热点选择“保持连接/不切换移动数据”后重试", e);
            }
        }
        socket.bind(new InetSocketAddress(route.local(), 0));
        socket.connect(new InetSocketAddress(route.remote(), port), 3000);
        socket.setSoTimeout(4000);
        return socket;
    }

    private void accept(ServerSocket server, int port) {
        try {
            while (!closed) {
                Socket socket = track(server.accept());
                if (!route.remote().equals(socket.getInetAddress())) {
                    socket.close();
                    continue;
                }
                socket.setTcpNoDelay(true);
                socket.setSoTimeout(10000);
                if (port == 10920) {
                    if (video != null) {
                        socket.close();
                        continue;
                    }
                    video = socket;
                    videoArrived.countDown();
                    threads.execute(() -> serveVideo(socket));
                } else if (port == 10921) {
                    threads.execute(() -> serveMedia(socket));
                } else {
                    threads.execute(() -> serveControl(socket));
                }
            }
        } catch (Exception e) {
            fail(e);
        }
    }

    private void serveControl(Socket socket) {
        try {
            while (!closed) {
                // The 500AC tags its requests with a session value in the reserved header word
                // (e.g. 0x20000 carried 219040 on car Wi-Fi); the official app echoes it on handshakes.
                TailingProtocol.Message request = TailingProtocol.read(socket.getInputStream(), true);
                int command = request.command();
                switch (command) {
                    case 0x10000:
                        sendControl(socket, 0x10001, null, request.id());
                        break;
                    case 0x10690:
                        sendControl(socket, command + 1, null);
                        break;
                    case 0x10010:
                        clientInfo(socket, request);
                        break;
                    case 0x103e0:
                        pendingSn = json(request).optString("sn");
                        sendControl(socket, 0x103e1, null);
                        sendSnResult();
                        break;
                    case 0x10450:
                        long time = System.currentTimeMillis();
                        sendControl(socket, 0x10451, new JSONObject().put("time", time)
                                .put("currentTime", time + TimeZone.getDefault().getOffset(time))
                                .put("currentTimeZone", TimeZone.getDefault().getID()).toString());
                        break;
                    case 0x104a0:
                    case 0x104c0:
                        // OTA endpoints and files are acknowledged but never opened or executed.
                        sendControl(socket, command + 1, null);
                        break;
                    case 0x70000000:
                        sendControl(socket, 0x70000001, null);
                        break;
                    case 0x20000:
                        dataControl = socket;
                        sendControl(socket, 0x20001, null, request.id());
                        sendControl(socket, 0x20020, display(2));
                        sendControl(socket, 0x20030, display(1));
                        sendControl(socket, 0x20050, null);
                        sendControl(socket, 0x205a0, "{\"isMaskVisible\":false}");
                        sendSnResult();
                        threads.execute(() -> displayKeepalive(socket));
                        break;
                    case 0x20021:
                    case 0x20031:
                    case 0x20051:
                    case 0x201c1:
                    case 0x201d1:
                    case 0x201e1:
                    case 0x20281:
                    case 0x20291:
                    case 0x20311:
                    case 0x80000010:
                        break;
                    default:
                        listener.log("500AC 控制通道暂不支持 0x" + Integer.toHexString(command));
                }
            }
        } catch (Exception e) {
            fail(e);
        }
    }

    private void clientInfo(Socket socket, TailingProtocol.Message request) throws Exception {
        JSONObject info = json(request);
        String huid = info.optString("HUID");
        if (huid.isEmpty()) throw new IOException("500AC 仪表未提供 HUID");
        if (!CHANNEL.equals(info.optString("channel")) || !info.optBoolean("supportScreenMirroring")) {
            throw new IOException("500AC 仪表通道或投屏能力与实验配置不一致");
        }
        instrumentIdentity = huid;
        Cipher rsa = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        rsa.init(Cipher.ENCRYPT_MODE, keys.getPrivate());
        signedIdentity = rsa.doFinal(huid.getBytes(StandardCharsets.UTF_8));
        JSONObject phone = new JSONObject().put("pxcVersion", "1.0.2").put("phoneUUID", phoneId)
                .put("phoneBrand", Build.BRAND).put("phoneModel", Build.MODEL)
                .put("phoneOsVersion", Integer.toString(Build.VERSION.SDK_INT)).put("phoneOs", "Android")
                .put("package", PROTOCOL_PACKAGE).put("versionCode", BuildConfig.VERSION_CODE)
                .put("token", 0)
                .put("pubkey", Base64.encodeToString(keys.getPublic().getEncoded(), Base64.NO_WRAP))
                .put("encryptedHUID", Base64.encodeToString(signedIdentity, Base64.NO_WRAP))
                .put("bluetoothName", Build.MODEL).put("supportH264IFrame", true)
                .put("supportFunction", 0)
                .put("appVersionFingerPrint", "CarWithin-" + BuildConfig.VERSION_NAME)
                .put("speechEngineType", 2);
        sendControl(socket, 0x10011, phone.toString());
        identified.countDown();
        listener.log("500AC 仪表身份已核对：Gemini / channel " + CHANNEL + "，HUName 为空属正常");
    }

    private synchronized void sendSnResult() throws Exception {
        String sn = pendingSn;
        Socket socket = dataControl;
        if (sn == null || sn.isEmpty() || socket == null) return;
        sendControl(socket, 0x201c0, new JSONObject().put("isOk", true).put("errCode", 0)
                .put("errMsg", "").put("id", sn).put("client_set", "").toString());
        pendingSn = null;
        listener.log("500AC SN 校验结果已回报");
    }

    private String display(int mode) throws Exception {
        android.view.WindowManager windows = context.getSystemService(android.view.WindowManager.class);
        android.view.Display display = windows.getDefaultDisplay();
        android.graphics.Point size = new android.graphics.Point();
        display.getRealSize(size);
        int width = mode == 2 ? Math.min(size.x, size.y) : size.x;
        int height = mode == 2 ? Math.max(size.x, size.y) : size.y;
        return new JSONObject().put("displayRotation", 0).put("width", width).put("height", height)
                .put("enableAccessibility", false).put("enableAOAHid", true).put("mode", mode).toString();
    }

    private void displayKeepalive(Socket socket) {
        try {
            int ticks = 0;
            while (!closed && !socket.isClosed()) {
                Thread.sleep(1000);
                sendControl(socket, 0x20020, display(2));
                if ((ticks++ & 1) == 0) {
                    sendControl(socket, 0x20030, display(1));
                    sendControl(socket, 0x205a0, "{\"isMaskVisible\":false}");
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            fail(e);
        }
    }

    private void serveMedia(Socket socket) {
        try {
            while (!closed) {
                TailingProtocol.Auxiliary request = TailingProtocol.readAuxiliary(socket.getInputStream());
                switch (request.command()) {
                    case 16:
                        configureMedia(socket, request);
                        break;
                    case 64:
                        socket.getOutputStream().write(TailingProtocol.auxiliary(65, request.token(), null));
                        socket.getOutputStream().flush();
                        break;
                    case 112:
                        if (configured.getCount() != 0) throw new IOException("500AC 在媒体配置前请求开流");
                        socket.getOutputStream().write(TailingProtocol.auxiliary(113, request.token(), null));
                        socket.getOutputStream().flush();
                        mediaStarted.countDown();
                        listener.log("500AC 已回应开流请求，视频通道使用 114 逐帧拉取");
                        break;
                    default:
                        listener.log("500AC 媒体通道暂不支持 0x" + Integer.toHexString(request.command()));
                }
            }
        } catch (Exception e) {
            fail(e);
        }
    }

    private void configureMedia(Socket socket, TailingProtocol.Auxiliary request) throws Exception {
        byte[] body = request.payload();
        CaptureConfiguration capture = captureConfiguration(body);
        if (identified.getCount() != 0 || signedIdentity == null) {
            throw new IOException("500AC 媒体配置早于有效仪表身份");
        }
        if (body.length < 32) throw new IOException("500AC 媒体配置缺少身份回显");
        byte[] echoed = Base64.decode(Arrays.copyOfRange(body, 32, body.length), Base64.DEFAULT);
        if (!Arrays.equals(echoed, signedIdentity)) throw new IOException("500AC 媒体身份回显不匹配");
        Cipher rsa = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        rsa.init(Cipher.DECRYPT_MODE, keys.getPublic());
        if (!instrumentIdentity.equals(new String(rsa.doFinal(echoed), StandardCharsets.UTF_8))) {
            throw new IOException("500AC 媒体身份校验失败");
        }
        ByteArrayOutputStream response = new ByteArrayOutputStream();
        response.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(capture.encoder())
                .putShort((short) capture.width()).putShort((short) capture.height()).array());
        if (capture.extension() != 0) response.write(capture.extension());
        socket.getOutputStream().write(TailingProtocol.auxiliary(17, request.token(), response.toByteArray()));
        socket.getOutputStream().flush();
        mediaWidth = capture.width();
        mediaHeight = capture.height();
        configured.countDown();
        listener.log("500AC 媒体配置：" + capture.width() + "×" + capture.height()
                + "，有效 FPS=" + capture.fps() + "，High@3.1");
    }

    static CaptureConfiguration captureConfiguration(byte[] body) throws IOException {
        if (body.length < 12) throw new IOException("500AC 媒体配置过短");
        ByteBuffer buffer = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);
        int width = buffer.getShort() & 65535;
        int height = buffer.getShort() & 65535;
        int reportedFps = buffer.getInt();
        int encoder = buffer.getInt();
        if (width < 240 || width > 1920 || height < 240 || height > 1080) {
            throw new IOException("500AC 媒体尺寸超出支持范围：" + width + "×" + height);
        }
        int alignedWidth = width & ~1;
        int alignedHeight = height % 2 == 0 ? height : height + 1;
        int fps = reportedFps >= 1 && reportedFps <= 60 ? reportedFps : 30;
        if (encoder == 0) encoder = 2;
        return new CaptureConfiguration(alignedWidth, alignedHeight, fps, encoder,
                body.length >= 30 ? body[29] : 0);
    }

    private void serveVideo(Socket socket) {
        try {
            OutputStream out = socket.getOutputStream();
            int emptyFrames = 0;
            while (!closed) {
                TailingProtocol.Auxiliary request = TailingProtocol.readAuxiliary(socket.getInputStream());
                if (request.command() != 114 || request.payload().length != 0) {
                    throw new IOException("500AC 逐帧请求格式不匹配");
                }
                if (emptyFrames < INITIAL_EMPTY_FRAMES) {
                    out.write(new byte[4]);
                    out.flush();
                    emptyFrames++;
                    if (emptyFrames == INITIAL_EMPTY_FRAMES) listener.log("500AC 已完成 3 次零长度开流响应");
                } else {
                    frameRequests.release();
                }
            }
        } catch (Exception e) {
            fail(e);
        }
    }

    void sendAvc(byte[] annexB) throws IOException {
        check();
        boolean startCode = annexB.length > 4 && annexB[0] == 0 && annexB[1] == 0
                && (annexB[2] == 1 || (annexB[2] == 0 && annexB[3] == 1));
        if (!startCode || annexB.length > 8 * 1024 * 1024) {
            throw new IOException("500AC H.264 Annex B 帧无效或过长");
        }
        try {
            if (!frameRequests.tryAcquire(10, TimeUnit.SECONDS)) {
                throw new SocketTimeoutException("等待 500AC 逐帧拉取超时");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("500AC 投屏已停止");
        }
        check();
        Socket socket = video;
        if (socket == null) throw new IOException("500AC 视频通道未连接");
        synchronized (socket) {
            OutputStream out = socket.getOutputStream();
            out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(annexB.length).array());
            out.write(annexB);
            out.flush();
        }
    }

    private void sendControl(Socket socket, int command, String json) throws IOException {
        sendControl(socket, command, json, 0);
    }

    private void sendControl(Socket socket, int command, String json, int tag) throws IOException {
        synchronized (socket) {
            socket.getOutputStream().write(TailingProtocol.message(command, tag, json));
            socket.getOutputStream().flush();
        }
    }

    private static JSONObject json(TailingProtocol.Message message) throws Exception {
        return new JSONObject(new String(message.payload(), StandardCharsets.UTF_8));
    }

    private <T extends Closeable> T track(T resource) throws IOException {
        resources.add(resource);
        if (closed) {
            resource.close();
            throw new IOException("500AC 会话已停止");
        }
        return resource;
    }

    private void check() throws IOException {
        if (failure != null) throw failure;
        if (closed) throw new IOException("500AC 会话已停止");
    }

    private void fail(Exception error) {
        if (!closed) {
            failure = error instanceof IOException ? (IOException) error : new IOException(error);
            close();
        }
    }

    @Override
    public void close() {
        closed = true;
        frameRequests.release();
        for (Closeable resource : resources) {
            try {
                resource.close();
            } catch (IOException ignored) {
            }
        }
        threads.shutdownNow();
    }
}
