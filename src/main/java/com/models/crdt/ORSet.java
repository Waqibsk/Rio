package com.models.crdt;

import java.util.*;
import java.util.stream.Collectors;

import com.models.CanonicalState;

public class ORSet<E> implements DeltaCRDT<ORSet<E>> {
  public record Dot(String nodeId, long seq) {
  }

  private final String nodeId;
  private long localSeq = 0;

  private final Map<E, Set<Dot>> entries = new HashMap<>();
  private final Map<String, Long> causalContext = new HashMap<>();

  public ORSet(String nodeId) {
    this.nodeId = nodeId;
  }

  public String nodeId() {
    return nodeId;
  }

  public Map<E, Set<Dot>> entriesView() {
    return Collections.unmodifiableMap(entries);
  }

  public Map<String, Long> causalContext() {
    return Collections.unmodifiableMap(causalContext);
  }

  public static ORSet<String> fromStringState(String nodeId, Map<String, Set<Dot>> entries,
      Map<String, Long> causalContext) {
    ORSet<String> set = new ORSet<>(nodeId);
    set.entries.putAll(entries);
    set.causalContext.putAll(causalContext);
    return set;
  }

  public ORSet<E> add(E element) {
    long nextSeq = ++localSeq;
    Dot dot = new Dot(this.nodeId, nextSeq);
    entries.computeIfAbsent(element, k -> new HashSet<>()).add(dot);
    causalContext.put(this.nodeId, nextSeq);
    ORSet<E> delta = new ORSet<>(this.nodeId);
    delta.entries.computeIfAbsent(element, k -> new HashSet<>()).add(dot);
    delta.causalContext.put(this.nodeId, nextSeq);
    return delta;
  }

  public ORSet<E> remove(E element) {
    Set<Dot> removedDots = entries.remove(element);

    ORSet<E> delta = new ORSet<>(this.nodeId);
    if (removedDots != null) {
      for (Dot d : removedDots) {
        delta.causalContext.merge(d.nodeId(), d.seq(), Math::max);
      }
    }
    return delta;
  }

  @Override
  public void join(ORSet<E> delta) {
    Iterator<Map.Entry<E, Set<Dot>>> it = entries.entrySet().iterator();
    while (it.hasNext()) {
      Map.Entry<E, Set<Dot>> entry = it.next();
      E elem = entry.getKey();
      Set<Dot> localDots = entry.getValue();
      Set<Dot> deltaDots = delta.entries.getOrDefault(elem, Collections.emptySet());
      localDots.removeIf(dot -> !deltaDots.contains(dot) && delta.hasSeen(dot));

      if (localDots.isEmpty()) {
        it.remove();
      }
    }

    delta.entries.forEach((elem, deltaDots) -> {
      for (Dot dot : deltaDots) {
        if (!this.hasSeen(dot)) {
          this.entries.computeIfAbsent(elem, k -> new HashSet<>()).add(dot);
        }
      }
    });

    delta.causalContext.forEach((id, seq) -> this.causalContext.merge(id, seq, Math::max));
  }

  private boolean hasSeen(Dot dot) {
    return causalContext.getOrDefault(dot.nodeId(), 0L) >= dot.seq();
  }

  public String canonicalState() {
    String entriesState = entries.entrySet().stream()
        .sorted(Comparator.comparing(entry -> CanonicalState.object(entry.getKey())))
        .map(entry -> CanonicalState.object(entry.getKey()) + "->"
            + CanonicalState.values(entry.getValue(),
                dot -> CanonicalState.string(dot.nodeId()) + "#" + dot.seq()))
        .collect(Collectors.joining(",", "[", "]"));
    return "entries=" + entriesState + ",context=" + CanonicalState.longs(causalContext);
  }

  @Override
  public boolean isEmpty() {
    return entries.isEmpty() && causalContext.isEmpty();
  }

  public Set<E> elements() {
    return Collections.unmodifiableSet(entries.keySet());
  }
}
