package com.protocol;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import com.models.crdt.DeltaCRDT;
import com.models.crdt.LWWRegister;
import com.models.crdt.ORSet;
import com.models.crdt.PNCounter;

/**
 * Deterministic ByteBuffer encoding for the CRDT states/deltas used by the
 * cluster. Strings are length-prefixed UTF-8 and maps are sorted by key, so the
 * same CRDT state always produces identical bytes (and therefore a stable hash
 * chain).
 */
public final class CrdtDeltaCodec {
  private static final int MAX_STRING_BYTES = 0xFFFE;
  private static final int NULL_STRING = 0xFFFF;

  public enum Kind {
    PN_COUNTER(1), LWW_REGISTER(2), OR_SET(3);

    private final int id;

    Kind(int id) {
      this.id = id;
    }

    public int id() {
      return id;
    }

    public static Kind fromId(int id) {
      for (Kind kind : values()) {
        if (kind.id == id) {
          return kind;
        }
      }
      throw new ProtocolException("Unknown CRDT kind: " + id);
    }
  }

  public sealed interface Delta permits PnCounterDelta, LwwRegisterDelta, OrSetDelta {
    Kind kind();
  }

  public record PnCounterDelta(String nodeId, Map<String, Long> p, Map<String, Long> n) implements Delta {
    public PnCounterDelta {
      p = Map.copyOf(p);
      n = Map.copyOf(n);
    }

    @Override
    public Kind kind() {
      return Kind.PN_COUNTER;
    }

    public PNCounter toCounter() {
      return PNCounter.fromState(nodeId, p, n);
    }
  }

  public record LwwRegisterDelta(String nodeId, String value, long timestamp, String writerId) implements Delta {
    @Override
    public Kind kind() {
      return Kind.LWW_REGISTER;
    }

    public LWWRegister<String> toRegister() {
      return LWWRegister.fromStringState(nodeId, value, timestamp, writerId);
    }
  }

  public record OrSetDelta(String nodeId, Map<String, Set<ORSet.Dot>> entries,
      Map<String, Long> causalContext) implements Delta {
    public OrSetDelta {
      Map<String, Set<ORSet.Dot>> copy = new TreeMap<>();
      entries.forEach((element, dots) -> copy.put(element, Set.copyOf(dots)));
      entries = Map.copyOf(copy);
      causalContext = Map.copyOf(causalContext);
    }

    @Override
    public Kind kind() {
      return Kind.OR_SET;
    }

    public ORSet<String> toSet() {
      return ORSet.fromStringState(nodeId, entries, causalContext);
    }
  }

  private CrdtDeltaCodec() {
  }

  public static byte[] encode(DeltaCRDT<?> delta) {
    Objects.requireNonNull(delta, "delta");
    if (delta instanceof PNCounter counter) {
      return encode(new PnCounterDelta(counter.nodeId(), counter.getPMap(), counter.getNMap()));
    }
    if (delta instanceof LWWRegister<?> register) {
      Object value = register.get();
      if (value != null && !(value instanceof String)) {
        throw new IllegalArgumentException("Only String LWWRegister values can be encoded");
      }
      return encode(new LwwRegisterDelta(register.nodeId(), (String) value,
          register.timestamp(), register.writerId()));
    }
    if (delta instanceof ORSet<?> set) {
      Map<String, Set<ORSet.Dot>> entries = new TreeMap<>();
      for (Map.Entry<?, Set<ORSet.Dot>> entry : set.entriesView().entrySet()) {
        if (!(entry.getKey() instanceof String element)) {
          throw new IllegalArgumentException("Only String ORSet elements can be encoded");
        }
        entries.put(element, entry.getValue());
      }
      return encode(new OrSetDelta(set.nodeId(), entries, set.causalContext()));
    }
    throw new IllegalArgumentException("Unsupported delta type: " + delta.getClass().getName());
  }

  public static byte[] encode(Delta delta) {
    Objects.requireNonNull(delta, "delta");
    if (delta instanceof PnCounterDelta value) {
      return encodePn(value);
    }
    if (delta instanceof LwwRegisterDelta value) {
      return encodeLww(value);
    }
    if (delta instanceof OrSetDelta value) {
      return encodeOrSet(value);
    }
    throw new IllegalArgumentException("Unsupported delta: " + delta.getClass().getName());
  }

  public static Delta decode(byte[] bytes) {
    Objects.requireNonNull(bytes, "bytes");
    ByteBuffer in = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN);
    if (!in.hasRemaining()) {
      throw new ProtocolException("Empty delta payload");
    }
    Kind kind = Kind.fromId(Byte.toUnsignedInt(in.get()));
    Delta delta = switch (kind) {
      case PN_COUNTER -> readPn(in);
      case LWW_REGISTER -> readLww(in);
      case OR_SET -> readOrSet(in);
    };
    if (in.hasRemaining()) {
      throw new ProtocolException("Trailing bytes in delta payload");
    }
    return delta;
  }

  private static byte[] encodePn(PnCounterDelta delta) {
    ByteBuffer out = ByteBuffer.allocate(1 + stringSize(delta.nodeId())
        + longMapSize(delta.p()) + longMapSize(delta.n()));
    out.put((byte) Kind.PN_COUNTER.id());
    writeString(out, delta.nodeId());
    writeLongMap(out, delta.p());
    writeLongMap(out, delta.n());
    return out.array();
  }

  private static PnCounterDelta readPn(ByteBuffer in) {
    String nodeId = requireString(readString(in), "nodeId");
    return new PnCounterDelta(nodeId, readLongMap(in), readLongMap(in));
  }

  private static byte[] encodeLww(LwwRegisterDelta delta) {
    ByteBuffer out = ByteBuffer.allocate(1 + stringSize(delta.nodeId()) + stringSize(delta.value())
        + Long.BYTES + stringSize(delta.writerId()));
    out.put((byte) Kind.LWW_REGISTER.id());
    writeString(out, delta.nodeId());
    writeString(out, delta.value());
    out.putLong(delta.timestamp());
    writeString(out, delta.writerId());
    return out.array();
  }

  private static LwwRegisterDelta readLww(ByteBuffer in) {
    String nodeId = requireString(readString(in), "nodeId");
    String value = readString(in);
    long timestamp = in.getLong();
    return new LwwRegisterDelta(nodeId, value, timestamp, readString(in));
  }

  private static byte[] encodeOrSet(OrSetDelta delta) {
    int size = 1 + stringSize(delta.nodeId()) + Integer.BYTES + Integer.BYTES;
    for (Map.Entry<String, Set<ORSet.Dot>> entry : delta.entries().entrySet()) {
      size += stringSize(entry.getKey()) + Integer.BYTES;
      for (ORSet.Dot dot : entry.getValue()) {
        size += stringSize(dot.nodeId()) + Long.BYTES;
      }
    }
    for (String nodeId : delta.causalContext().keySet()) {
      size += stringSize(nodeId) + Long.BYTES;
    }

    ByteBuffer out = ByteBuffer.allocate(size);
    out.put((byte) Kind.OR_SET.id());
    writeString(out, delta.nodeId());
    out.putInt(delta.entries().size());
    delta.entries().entrySet().stream()
        .sorted(Map.Entry.comparingByKey())
        .forEach(entry -> {
          writeString(out, entry.getKey());
          out.putInt(entry.getValue().size());
          entry.getValue().stream()
              .sorted(Comparator.comparing(ORSet.Dot::nodeId).thenComparingLong(ORSet.Dot::seq))
              .forEach(dot -> {
                writeString(out, dot.nodeId());
                out.putLong(dot.seq());
              });
        });
    writeLongMap(out, delta.causalContext());
    return out.array();
  }

  private static OrSetDelta readOrSet(ByteBuffer in) {
    String nodeId = requireString(readString(in), "nodeId");
    int entryCount = in.getInt();
    checkCount(in, entryCount, 6);
    Map<String, Set<ORSet.Dot>> entries = new TreeMap<>();
    for (int i = 0; i < entryCount; i++) {
      String element = requireString(readString(in), "element");
      int dotCount = in.getInt();
      checkCount(in, dotCount, 10);
      Set<ORSet.Dot> dots = new TreeSet<>(
          Comparator.comparing(ORSet.Dot::nodeId).thenComparingLong(ORSet.Dot::seq));
      for (int j = 0; j < dotCount; j++) {
        String dotNode = requireString(readString(in), "dot nodeId");
        dots.add(new ORSet.Dot(dotNode, in.getLong()));
      }
      entries.put(element, dots);
    }
    return new OrSetDelta(nodeId, entries, readLongMap(in));
  }

  private static void writeLongMap(ByteBuffer out, Map<String, Long> values) {
    out.putInt(values.size());
    new TreeMap<>(values).forEach((key, value) -> {
      writeString(out, key);
      out.putLong(value);
    });
  }

  private static Map<String, Long> readLongMap(ByteBuffer in) {
    int count = in.getInt();
    checkCount(in, count, 10);
    Map<String, Long> values = new TreeMap<>();
    for (int i = 0; i < count; i++) {
      values.put(requireString(readString(in), "map key"), in.getLong());
    }
    return values;
  }

  private static void writeString(ByteBuffer out, String value) {
    if (value == null) {
      out.putShort((short) NULL_STRING);
      return;
    }
    byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
    if (bytes.length > MAX_STRING_BYTES) {
      throw new ProtocolException("String too long: " + bytes.length);
    }
    out.putShort((short) bytes.length).put(bytes);
  }

  private static String readString(ByteBuffer in) {
    int length = Short.toUnsignedInt(in.getShort());
    if (length == NULL_STRING) {
      return null;
    }
    byte[] bytes = new byte[length];
    in.get(bytes);
    return new String(bytes, StandardCharsets.UTF_8);
  }

  private static int stringSize(String value) {
    return Short.BYTES + (value == null ? 0 : value.getBytes(StandardCharsets.UTF_8).length);
  }

  private static int longMapSize(Map<String, Long> values) {
    int size = Integer.BYTES;
    for (String key : values.keySet()) {
      size += stringSize(key) + Long.BYTES;
    }
    return size;
  }

  private static String requireString(String value, String field) {
    if (value == null) {
      throw new ProtocolException("Null " + field + " in delta payload");
    }
    return value;
  }

  private static void checkCount(ByteBuffer in, int count, int minBytesPerEntry) {
    if (count < 0 || (long) count * minBytesPerEntry > in.remaining()) {
      throw new ProtocolException("Invalid collection size: " + count);
    }
  }
}
