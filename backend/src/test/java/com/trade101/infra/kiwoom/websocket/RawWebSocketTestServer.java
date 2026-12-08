package com.trade101.infra.kiwoom.websocket;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** 분할 프레임과 TCP 단절을 제어하기 위한 테스트 서버다. */
final class RawWebSocketTestServer implements AutoCloseable {
    private final ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
    private final CompletableFuture<Socket> connection = new CompletableFuture<>();
    private final CompletableFuture<Void> stopped = new CompletableFuture<>();
    private final Thread worker;
    private final boolean acknowledgeClose;
    final CompletableFuture<Void> closeReceived = new CompletableFuture<>();
    final CompletableFuture<Integer> closeStatusReceived = new CompletableFuture<>();
    final BlockingQueue<byte[]> pongs = new LinkedBlockingQueue<>();
    final BlockingQueue<String> requests = new LinkedBlockingQueue<>();
    final CompletableFuture<Void> disconnected = new CompletableFuture<>();

    RawWebSocketTestServer() throws Exception {
        this(true);
    }

    RawWebSocketTestServer(boolean acknowledgeClose) throws Exception {
        this.acknowledgeClose = acknowledgeClose;
        worker = new Thread(this::serve, "raw-websocket-test-peer");
        worker.setDaemon(true);
        worker.start();
    }

    URI uri() {
        return URI.create("ws://127.0.0.1:" + server.getLocalPort() + "/api/websocket");
    }

    private void serve() {
        try (var socket = server.accept()) {
            socket.setSoTimeout(5000);
            handshake(socket);
            connection.complete(socket);
            readFrames(socket);
        } catch (Exception error) {
            connection.completeExceptionally(error);
        } finally {
            disconnected.complete(null);
            stopped.complete(null);
        }
    }

    private void handshake(Socket socket) throws Exception {
        InputStream input = socket.getInputStream();
        var header = new StringBuilder();
        while (!header.toString().endsWith("\r\n\r\n")) {
            header.append((char) readByte(input));
        }

        String key = header.toString().lines()
                .filter(line -> line.toLowerCase(java.util.Locale.ROOT).startsWith("sec-websocket-key:"))
                .findFirst().orElseThrow().split(":", 2)[1].trim();
        String accept = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1")
                .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.US_ASCII)));

        OutputStream output = socket.getOutputStream();
        output.write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\n"
                + "Connection: Upgrade\r\nSec-WebSocket-Accept: " + accept + "\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII));
        output.flush();
    }

    private void readFrames(Socket socket) throws Exception {
        InputStream input = socket.getInputStream();
        while (true) {
            int opcode = readByte(input) & 0x0f;
            int sizeAndMask = readByte(input);
            int size = sizeAndMask & 0x7f;
            if (size == 126) {
                size = (readByte(input) << 8) | readByte(input);
            }
            if (size == 127) {
                throw new IllegalArgumentException("테스트 요청 프레임이 너무 큽니다");
            }

            byte[] mask = (sizeAndMask & 0x80) != 0 ? readBytes(input, 4) : null;
            byte[] payload = readBytes(input, size);
            if (mask != null) {
                for (int i = 0; i < size; i++) {
                    payload[i] ^= mask[i % 4];
                }
            }

            if (opcode == 1) {
                String text = new String(payload, StandardCharsets.UTF_8);
                if (text.contains("\"trnm\":\"LOGIN\"")) {
                    writeFrame(socket, 0x81, "{\"trnm\":\"LOGIN\",\"return_code\":0}"
                            .getBytes(StandardCharsets.UTF_8));
                } else {
                    requests.add(text);
                }
            } else if (opcode == 10) {
                pongs.add(payload);
            } else if (opcode == 8) {
                closeReceived.complete(null);
                closeStatusReceived.complete(payload.length >= 2
                        ? ((payload[0] & 0xff) << 8) | (payload[1] & 0xff) : -1);
                if (acknowledgeClose) {
                    writeFrame(socket, 0x88, payload);
                    return;
                }
            }
        }
    }

    void sendFragment(String text, boolean first, boolean last) throws Exception {
        int opcode = first ? 1 : 0;
        if (last) {
            opcode |= 0x80;
        }
        writeFrame(connection.get(3, TimeUnit.SECONDS), opcode, text.getBytes(StandardCharsets.UTF_8));
    }

    void sendText(String text) throws Exception {
        sendFragment(text, true, true);
    }

    void sendControlPing(byte[] payload) throws Exception {
        writeFrame(connection.get(3, TimeUnit.SECONDS), 0x89, payload);
    }

    void sendClose(int status) throws Exception {
        writeFrame(connection.get(3, TimeUnit.SECONDS), 0x88,
                new byte[]{(byte) (status >> 8), (byte) status});
    }

    void closeTcp() throws Exception {
        connection.get(3, TimeUnit.SECONDS).close();
    }

    private synchronized void writeFrame(Socket socket, int opcode, byte[] bytes) throws Exception {
        var frame = new ByteArrayOutputStream(bytes.length + 4);
        frame.write(opcode);
        if (bytes.length < 126) {
            frame.write(bytes.length);
        } else {
            frame.write(126);
            frame.write(bytes.length >> 8);
            frame.write(bytes.length & 0xff);
        }
        frame.writeBytes(bytes);
        OutputStream output = socket.getOutputStream();
        frame.writeTo(output);
        output.flush();
    }

    private int readByte(InputStream input) throws Exception {
        int value = input.read();
        if (value < 0) {
            throw new EOFException();
        }
        return value;
    }

    private byte[] readBytes(InputStream input, int size) throws Exception {
        byte[] result = input.readNBytes(size);
        if (result.length != size) {
            throw new EOFException();
        }
        return result;
    }

    @Override
    public void close() throws Exception {
        server.close();
        Socket socket = connection.getNow(null);
        if (socket != null) {
            socket.close();
        }
        stopped.get(3, TimeUnit.SECONDS);
    }
}
