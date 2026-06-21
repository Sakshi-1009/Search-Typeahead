package com.typeahead.app.cache;

import org.springframework.stereotype.Component;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.nio.charset.StandardCharsets;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.List;

/**
 * Consistent hashing ring used to decide which logical Redis node owns a
 * given cache key (in our case, a search prefix).
 *
 * Why consistent hashing instead of `hash(key) % numNodes`:
 * With simple modulo hashing, adding or removing a single cache node
 * remaps almost EVERY key to a different node (because numNodes changes),
 * which would cause a cache stampede - the entire suggestion cache would
 * effectively go cold at once when we scale the cache layer up or down.
 *
 * Consistent hashing places both nodes and keys on a hash ring (0 to
 * 2^32-1). A key is owned by the first node found walking clockwise from
 * the key's position. When a node is added/removed, only the keys between
 * that node and its predecessor on the ring move - on average only
 * (1/numNodes) of keys are remapped, not all of them.
 *
 * Virtual nodes: a single physical node is hashed multiple times
 * (with suffixes like "node1#0", "node1#1", ...) and each hash is placed
 * on the ring. This spreads each physical node's ownership across many
 * smaller arcs of the ring, which gives much more even key distribution
 * than one point per node (otherwise a node could randomly own a huge
 * arc just by the luck of its single hash value).
 */
@Component
public class ConsistentHashRing {

    private final SortedMap<Long, String> ring = new TreeMap<>();
    private final int virtualNodesPerNode;
    private final List<String> physicalNodes;

    public ConsistentHashRing(List<String> physicalNodes, int virtualNodesPerNode) {
        this.physicalNodes = physicalNodes;
        this.virtualNodesPerNode = virtualNodesPerNode;
        for (String node : physicalNodes) {
            addNode(node);
        }
    }

    public void addNode(String node) {
        for (int i = 0; i < virtualNodesPerNode; i++) {
            long hash = hash(node + "#VN" + i);
            ring.put(hash, node);
        }
    }

    public void removeNode(String node) {
        for (int i = 0; i < virtualNodesPerNode; i++) {
            long hash = hash(node + "#VN" + i);
            ring.remove(hash);
        }
    }

    /**
     * Returns the physical node responsible for the given key, by walking
     * clockwise from the key's hash position to the nearest virtual node.
     */
    public String getNodeForKey(String key) {
        if (ring.isEmpty()) {
            throw new IllegalStateException("Consistent hash ring has no nodes");
        }
        long hash = hash(key);
        SortedMap<Long, String> tailMap = ring.tailMap(hash);
        Long nodeHash = tailMap.isEmpty() ? ring.firstKey() : tailMap.firstKey();
        return ring.get(nodeHash);
    }

    public List<String> getPhysicalNodes() {
        return physicalNodes;
    }

    /**
     * MD5-based 64-bit hash (we only use the top 8 bytes), chosen for good
     * uniform distribution across the ring. Not used for any security
     * purpose, purely for key spreading.
     */
    private long hash(String key) {
        try {
            MessageDigest md5 = MessageDigest.getInstance("MD5");
            byte[] digest = md5.digest(key.getBytes(StandardCharsets.UTF_8));
            long h = 0;
            for (int i = 0; i < 8; i++) {
                h = (h << 8) | (digest[i] & 0xFF);
            }
            return h;
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("MD5 algorithm not available", e);
        }
    }
}
