package com.synccloud.filesync.service;

import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.service.CrawlerSiteAccountDailyQuotaService.Reservation;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class ChapterQuotaAttemptService {
    private final JdbcTemplate jdbc;
    private final CrawlerSiteAccountDailyQuotaService quota;

    private void lock(long accountId, String attempt) {
        if (!attempt.matches("[a-zA-Z0-9_-]{1,64}")) throw new BusinessException("额度尝试标识无效");
        // 与已有的额度 UPDATE 共用行锁，确保超时重试只创建一条流水。
        if (jdbc.queryForList("select id from crawler_site_account where id=? for update", Long.class, accountId).isEmpty()) {
            throw new BusinessException("站点账户不存在");
        }
    }

    public Reservation reserve(long accountId, Long taskId, String attempt) {
        if (attempt == null) return quota.reserve(accountId);
        lock(accountId, attempt);
        var existing = jdbc.query("select * from crawler_chapter_attempt where account_id=? and attempt_id=? for update",
                (rs, i) -> new Reservation(rs.getBoolean("allowed") && !rs.getBoolean("released"), accountId,
                        rs.getDate("usage_date").toLocalDate(), rs.getInt("used_count"),
                        (Integer) rs.getObject("limit_count"), (Integer) rs.getObject("remaining_count")),
                accountId, attempt);
        if (!existing.isEmpty()) return existing.get(0);
        var result = quota.reserve(accountId);
        jdbc.update("""
                insert into crawler_chapter_attempt
                (account_id, attempt_id, task_id, usage_date, allowed, used_count, limit_count, remaining_count)
                values (?,?,?,?,?,?,?,?)
                """, accountId, attempt, taskId, result.usageDate(), result.allowed(),
                result.used(), result.limit(), result.remaining());
        return result;
    }

    public void release(long accountId, String attempt) {
        if (attempt == null) {
            quota.release(accountId);
            return;
        }
        lock(accountId, attempt);
        int changed = jdbc.update("""
                update crawler_chapter_attempt set released=true where account_id=? and attempt_id=?
                and allowed=true and released=false and limit_count>0 and usage_date=?
                """, accountId, attempt, quota.today());
        if (changed == 1) quota.release(accountId);
    }
}
