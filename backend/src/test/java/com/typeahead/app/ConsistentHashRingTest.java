package com.typeahead.app;

import com.typeahead.app.cache.ConsistentHashRing;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class ConsistentHashRingTest {

    @Test
    void distributesKeysReasonablyEvenlyAcrossNodes() {
        List<String> nodes = List.of("node1", "node2", "node3");
        ConsistentHashRing ring = new ConsistentHashRing(nodes, 150);

        Map<String, Integer> distribution = new HashMap<>();
        int sampleSize = 10_000;
        for (int i = 0; i < sampleSize; i++) {
            String key = "prefix-" + i;
            String owner = ring.getNodeForKey(key);
            distribution.merge(owner, 1, Integer::sum);
        }

        // With 150 virtual nodes per physical node, distribution should be
        // reasonably close to even (within ~20% of the ideal third).
        int idealShare = sampleSize / nodes.size();
        for (String node : nodes) {
            int actual = distribution.getOrDefault(node, 0);
            double deviation = Math.abs(actual - idealShare) / (double) idealShare;
            assertTrue(deviation < 0.2,
                    "Node " + node + " got " + actual + " keys, expected near " + idealShare);
        }
    }

    @Test
    void sameKeyAlwaysMapsToSameNode() {
        ConsistentHashRing ring = new ConsistentHashRing(List.of("a", "b", "c"), 100);
        String node1 = ring.getNodeForKey("iphone");
        String node2 = ring.getNodeForKey("iphone");
        assertEquals(node1, node2);
    }

    @Test
    void removingNodeOnlyRemapsAFractionOfKeys() {
        List<String> nodes = new ArrayList<>(List.of("node1", "node2", "node3"));
        ConsistentHashRing ring = new ConsistentHashRing(nodes, 150);

        int sampleSize = 5000;
        Map<String, String> before = new HashMap<>();
        for (int i = 0; i < sampleSize; i++) {
            String key = "prefix-" + i;
            before.put(key, ring.getNodeForKey(key));
        }

        // Simulate removing node3 from the ring (e.g. it went down)
        ring.removeNode("node3");

        int remapped = 0;
        for (int i = 0; i < sampleSize; i++) {
            String key = "prefix-" + i;
            String newOwner = ring.getNodeForKey(key);
            if (!newOwner.equals(before.get(key))) {
                remapped++;
            }
        }

        double remapRatio = remapped / (double) sampleSize;
        // Only keys that were owned by node3 should move (~1/3 of keys),
        // not all of them - this is the core benefit of consistent hashing
        // over naive modulo hashing.
        assertTrue(remapRatio < 0.45,
                "Expected roughly 1/3 of keys to remap, but " + (remapRatio * 100) + "% did");
    }
}
