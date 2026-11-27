package com.models;

import java.util.Collection;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Deterministicencodings used as Merkle tree leaves. */
public final class CanonicalState {
  private CanonicalState() {
  }

  public static String string(String value) {
    return value == null ? "N" : "S" + value.length() + ":" + value;
  }

  public static String object(Object value) {
    return value == null ? "N" : string(value.toString());
  }

  public static String longs(Map<String, Long> values) {
    return values.entrySet().stream()
        .sorted(Map.Entry.comparingByKey())
        .map(entry -> string(entry.getKey()) + "=" + entry.getValue())
        .collect(Collectors.joining(",", "[", "]"));
  }

  public static <T> String values(Collection<T> values, Function<T, String> encode) {
    return values.stream()
        .map(encode)
        .sorted()
        .collect(Collectors.joining(",", "[", "]"));
  }
}
