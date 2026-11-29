package com.sync;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.util.ArrayDeque;

import com.protocol.BinaryWireProtocol;
import com.protocol.Compression;
import com.protocol.Frame;
import com.protocol.FrameDecoder;
import com.protocol.MessageType;

/** Minimal blocking client used by the relay integration tests. */
final class TestClient implements AutoCloseable {
  private final Socket socket;
  private final InputStream input;
  private final OutputStream output;
  private final FrameDecoder decoder = new FrameDecoder();
  private final ArrayDeque<Frame> ready = new ArrayDeque<>();
  private final byte[] buffer = new byte[8192];

  TestClient(int port) throws IOException {
    this.socket = new Socket("127.0.0.1", port);
    this.socket.setSoTimeout(2000);
    this.socket.setTcpNoDelay(true);
    this.input = socket.getInputStream();
    this.output = socket.getOutputStream();
  }

  long handshake(long clientId) throws IOException {
    send(new Frame(MessageType.PING, Compression.NONE, SyncProtocol.handshake(clientId)));
    Frame reply = next();
    if (reply.type() != MessageType.PING) {
      throw new IOException("Expected PING handshake reply, got " + reply.type());
    }
    return SyncProtocol.clientId(reply.payload());
  }

  void send(Frame frame) throws IOException {
    output.write(BinaryWireProtocol.encode(frame));
    output.flush();
  }

  void sendSplit(Frame frame) throws IOException {
    byte[] encoded = BinaryWireProtocol.encode(frame);
    for (int offset = 0; offset < encoded.length; offset += 3) {
      int end = Math.min(offset + 3, encoded.length);
      output.write(java.util.Arrays.copyOfRange(encoded, offset, end));
      output.flush();
    }
  }

  Frame next() throws IOException {
    while (!ready.isEmpty()) {
      return ready.removeFirst();
    }
    while (true) {
      int read = input.read(buffer);
      if (read < 0) {
        throw new IOException("Connection closed by server");
      }
      ready.addAll(decoder.accept(java.nio.ByteBuffer.wrap(buffer, 0, read)));
      if (!ready.isEmpty()) {
        return ready.removeFirst();
      }
    }
  }

  @Override
  public void close() throws IOException {
    socket.close();
  }
}
