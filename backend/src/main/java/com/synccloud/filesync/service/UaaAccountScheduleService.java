package com.synccloud.filesync.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.entity.CrawlerSiteAccount;
import com.synccloud.filesync.repository.CrawlerSiteAccountRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class UaaAccountScheduleService {
    private final ObjectProvider<StringRedisTemplate> redisProvider;
    private final ObjectMapper crawlerObjectMapper;
    private final CrawlerSiteAccountRepository accounts;
    private final CrawlerSiteAccountDailyQuotaService quota;

    public record Snapshot(String label, Integer dailyChapterLimit, Integer todayRemaining,
                           String state, int position, int tasks, List<Snapshot> accounts,
                           int activeCount, int pendingChapters, int savedChapters, int completedPrefix) {
        public Snapshot(String label, Integer limit, Integer remaining, String state, int position, int tasks) {
            this(label, limit, remaining, state, position, tasks, null, 0, 0, 0, 0);
        }
    }

    private static java.util.stream.Stream<JsonNode> entries(JsonNode node) {
        if (!node.path("accounts").isArray()) return java.util.stream.Stream.of(node);
        return java.util.stream.StreamSupport.stream(node.path("accounts").spliterator(), false);
    }

    private static int priority(JsonNode node) {
        return switch (node.path("state").asText()) {
            case "READING" -> 0;
            case "INTERVAL" -> 1;
            case "WAITING" -> 2;
            default -> 3;
        };
    }

    public Map<Long, Snapshot> list(List<Long> ids) {
        var redis = redisProvider.getIfAvailable();
        var tasks = ids.stream().distinct().limit(101).toList();
        if (redis == null || tasks.isEmpty()) return Map.of();
        List<String> values;
        try {
            values = redis.opsForValue().multiGet(tasks.stream()
                    .map(id -> "crawler:{uaa}:account:task:" + id).toList());
        } catch (DataAccessException unavailable) {
            return Map.of();
        }
        if (values == null) return Map.of();
        Map<Long, JsonNode> states = new HashMap<>();
        for (int i = 0; i < values.size(); i++) {
            if (values.get(i) == null) continue;
            try {
                var node = crawlerObjectMapper.readTree(values.get(i));
                if (node.path("accountId").asLong() > 0 || node.path("accounts").isArray()) states.put(tasks.get(i), node);
            } catch (JsonProcessingException ignored) {
                // 单条临时状态异常不影响同页其它任务。
            }
        }
        if (states.isEmpty()) return Map.of();
        var accountIds = states.values().stream().flatMap(UaaAccountScheduleService::entries)
                .map(n -> n.path("accountId").asLong()).distinct().sorted().toList();
        var byId = accounts.findAllById(accountIds).stream()
                .filter(a -> "uaa".equalsIgnoreCase(a.getSiteCode()))
                .collect(Collectors.toMap(CrawlerSiteAccount::getId, Function.identity()));
        Map<Long, Snapshot> result = new HashMap<>();
        states.forEach((id, node) -> {
            var rows = entries(node).filter(n -> byId.containsKey(n.path("accountId").asLong()))
                    .sorted(java.util.Comparator.comparingInt(UaaAccountScheduleService::priority)
                            .thenComparingLong(n -> n.path("accountId").asLong()))
                    .map(n -> {
                        var account = byId.get(n.path("accountId").asLong());
                        return new Snapshot(account.getLabel(), account.getDailyChapterLimit(),
                                quota.todayRemaining(account), n.path("state").asText(),
                                n.path("position").asInt(), n.path("tasks").asInt());
                    }).toList();
            if (!node.path("accounts").isArray()) {
                if (!rows.isEmpty()) result.put(id, rows.get(0));
                return;
            }
            var first = rows.isEmpty() ? new Snapshot("等待分配", null, null, "WAITING", 0, 0) : rows.get(0);
            result.put(id, new Snapshot(first.label(), first.dailyChapterLimit(), first.todayRemaining(),
                    first.state(), first.position(), first.tasks(), rows, rows.size(),
                    node.path("pendingChapters").asInt(), node.path("savedChapters").asInt(),
                    node.path("completedPrefix").asInt()));
        });
        return result;
    }
}
