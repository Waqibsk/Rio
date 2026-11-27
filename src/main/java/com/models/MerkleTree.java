package com.models;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

/**
 * Binary Merkle tree over string leaves. Leaves are hashed with a domain
 * prefix so that they cannot be confused with internal nodes.
 */
public final class MerkleTree {
  private static final byte LEAF_PREFIX = 0x00;
  private static final byte INTERNAL_PREFIX = 0x01;
  private static final HexFormat HEX = HexFormat.of();

  private final List<String> leaves;
  private final List<List<byte[]>> levels;
  private final byte[] root;

  public MerkleTree(List<String> leaves) {
    Objects.requireNonNull(leaves, "leaves");
    if (leaves.isEmpty()) {
      throw new IllegalArgumentException("A Merkle tree needs at least one leaf.");
    }

    this.leaves = List.copyOf(leaves);

    List<byte[]> leafHashes = this.leaves.stream().map(MerkleTree::hashLeaf).toList();
    this.levels = buildLevels(leafHashes);
    this.root = this.levels.get(this.levels.size() - 1).get(0).clone();
  }

  public byte[] getRoot() {
    return root.clone();
  }

  public String getRootHex() {
    return HEX.formatHex(root);
  }

  public int size() {
    return leaves.size();
  }

  public String getLeaf(int index) {
    return leaves.get(index);
  }

  public List<byte[]> getProof(int index) {
    if (index < 0 || index >= leaves.size()) {
      throw new IndexOutOfBoundsException("leaf index: " + index);
    }

    List<byte[]> proof = new ArrayList<>();
    int position = index;
    for (int level = 0; level < levels.size() - 1; level++) {
      List<byte[]> nodes = levels.get(level);
      int sibling = position ^ 1;
      proof.add(nodes.get(sibling < nodes.size() ? sibling : position).clone());
      position /= 2;
    }
    return proof;
  }

  public boolean verify(int index, String leaf) {
    byte[] hash = hashLeaf(leaf);
    int position = index;
    for (byte[] sibling : getProof(index)) {
      hash = position % 2 == 0 ? hashNode(hash, sibling) : hashNode(sibling, hash);
      position /= 2;
    }
    return MessageDigest.isEqual(hash, root);
  }

  private static List<List<byte[]>> buildLevels(List<byte[]> leaves) {
    List<List<byte[]>> levels = new ArrayList<>();
    List<byte[]> current = new ArrayList<>(leaves);
    levels.add(List.copyOf(current));

    while (current.size() > 1) {
      List<byte[]> parents = new ArrayList<>();
      for (int i = 0; i < current.size(); i += 2) {
        byte[] left = current.get(i);
        byte[] right = i + 1 < current.size() ? current.get(i + 1) : left;
        parents.add(hashNode(left, right));
      }
      current = parents;
      levels.add(List.copyOf(current));
    }
    return List.copyOf(levels);
  }

  private static byte[] hashLeaf(String leaf) {
    return digest(LEAF_PREFIX, leaf.getBytes(StandardCharsets.UTF_8));
  }

  private static byte[] hashNode(byte[] left, byte[] right) {
    return digest(INTERNAL_PREFIX, left, right);
  }

  private static byte[] digest(byte prefix, byte[]... parts) {
    try {
      ByteArrayOutputStream input = new ByteArrayOutputStream();
      input.write(prefix);
      for (byte[] part : parts) {
        input.writeBytes(part);
      }
      return MessageDigest.getInstance("SHA-256").digest(input.toByteArray());
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is not available.", e);
    }
  }
}
