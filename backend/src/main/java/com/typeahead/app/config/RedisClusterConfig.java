package com.typeahead.app.config;

import com.typeahead.app.cache.ConsistentHashRing;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Wires up one RedisTemplate per logical cache node (redis-node1..3) and
 * builds the ConsistentHashRing that decides which node owns a given key.
 *
 * Each "node" here is a genuinely separate Redis instance in
 * docker-compose, so this demonstrates real cache distribution, not just
 * separate key prefixes on a single Redis.
 */
@Configuration
public class RedisClusterConfig {

    @Value("${typeahead.cache.nodes}")
    private String nodesConfig; // e.g. "redis-node1:6379,redis-node2:6379,redis-node3:6379"

    @Value("${typeahead.cache.virtual-nodes-per-node}")
    private int virtualNodesPerNode;

    @Bean
    public Map<String, RedisTemplate<String, String>> redisNodeTemplates() {
        Map<String, RedisTemplate<String, String>> templates = new LinkedHashMap<>();

        for (String nodeAddress : nodesConfig.split(",")) {
            String[] parts = nodeAddress.trim().split(":");
            String host = parts[0];
            int port = Integer.parseInt(parts[1]);

            RedisStandaloneConfiguration standaloneConfig =
                    new RedisStandaloneConfiguration(host, port);
            LettuceConnectionFactory connectionFactory =
                    new LettuceConnectionFactory(standaloneConfig);
            connectionFactory.afterPropertiesSet();

            RedisTemplate<String, String> template = new RedisTemplate<>();
            template.setConnectionFactory(connectionFactory);
            template.setKeySerializer(new StringRedisSerializer());
            template.setValueSerializer(new StringRedisSerializer());
            template.afterPropertiesSet();

            templates.put(nodeAddress.trim(), template);
        }

        return templates;
    }

    @Bean
    public ConsistentHashRing consistentHashRing() {
        List<String> nodeNames = List.of(nodesConfig.split(","))
                .stream().map(String::trim).toList();
        return new ConsistentHashRing(nodeNames, virtualNodesPerNode);
    }
}
