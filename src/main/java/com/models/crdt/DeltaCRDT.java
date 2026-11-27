package com.models.crdt;

public interface DeltaCRDT<T extends DeltaCRDT<T>> {
  void join(T delta);

  boolean isEmpty();
}
