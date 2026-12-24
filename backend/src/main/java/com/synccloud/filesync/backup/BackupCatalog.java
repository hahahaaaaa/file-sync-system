package com.synccloud.filesync.backup;

import java.util.*;

/** Ordered parent-first. SQL identifiers only come from this registry, never the package. */
final class BackupCatalog {
    record Part(String module, String category, String label, String table, String title,
                List<String> match, List<String> columns) {
        String key() { return module + "/" + category; }
        String path() { return "modules/" + key() + ".ndjson"; }
        String pk() { return columns.get(0); }
        boolean generated() {
            return pk().equals("id") && !Set.of("reader_engine_config", "follow_global_config", "backup_plan", "webdav_server").contains(table);
        }
        boolean content() {
            return module.equals("PERSONAL") || category.equals("shelf") || category.equals("subscriptions")
                    || (module.equals("LIBRARY") && !Set.of("tags", "ignore").contains(category));
        }
        String predicate() {
            return switch (category) {
                case "blacklist", "whitelist" -> "scope='FILE' AND list_type='" + category.toUpperCase(Locale.ROOT) + "'";
                case "filters" -> "scope='CRAWL'";
                case "schedules" -> "cron_expression IS NOT NULL AND cron_expression<>''";
                case "sites" -> "deleted_at IS NULL";
                default -> "1=1";
            };
        }
    }

    record Selection(String module, String category, String selection, List<String> ids) {
        String key() { return module + "/" + category; }
        boolean all() { return "ALL".equals(selection); }
    }

    static void check(boolean valid, String message) {
        if (!valid) throw new IllegalArgumentException(message);
    }

    static Map<Part, Selection> scope(List<Selection> values) {
        check(values != null && !values.isEmpty(), "请选择备份范围");
        Map<Part, Selection> result = new LinkedHashMap<>();
        for (Part p : PARTS) for (Selection s : values) {
            if (!p.key().equals(s.key())) continue;
            check(result.put(p, s) == null, "类别重复");
            if (s.all()) check(s.ids == null || s.ids.isEmpty(), "全选不能附带记录 ID");
            else check("SELECTED".equals(s.selection) && s.ids != null && !s.ids.isEmpty()
                    && s.ids.size() <= 10000
                    && !Set.of("novel_article_source", "novel_chapter_source").contains(p.table)
                    && s.ids.stream().allMatch(id -> id != null && !id.isBlank())
                    && new HashSet<>(s.ids).size() == s.ids.size(), "请选择有效记录");
        }
        check(result.size() == values.size(), "未知备份类别");
        return result;
    }

    private static Part entry(String module, String category, String label, String table,
                              String title, String keys, String cols) {
        return new Part(module, category, label, table, title, List.of(keys.split(",")), List.of(cols.split(" ")));
    }

    static final List<Part> PARTS = List.of(
        entry("STORAGE", "oauth", "网盘授权", "oauth_token", "account_name", "provider,account_id",
                "id access_token account_id account_name active client_id client_secret created_at expires_at provider redirect_uri refresh_token requires_reauth updated_at"),
        entry("STORAGE", "cloud", "对象存储与WebDAV", "cloud_account", "name", "provider,name,endpoint,bucket",
                "id access_key_id access_key_secret access_key_secret_env bucket created_at enabled endpoint name prefix provider region session_token session_token_env updated_at"),
        entry("SYSTEM", "webdav", "WebDAV 服务配置", "webdav_server", "id", "id",
                "id username password enabled range_requests_enabled"),
        entry("SYSTEM", "limits", "限流策略", "rate_limit_policy", "provider", "provider,account_id,cloud_account_id",
                "id account_id cloud_account_id created_at email_notify enabled provider strategy updated_at wait_seconds"),
        entry("SYSTEM", "mail", "邮件通知", "notification_email_config", "id", "smtp_host,smtp_username",
                "id created_at enabled from_address notify_end_time notify_interval_minutes notify_start_time smtp_host smtp_password smtp_password_env smtp_port smtp_username ssl_enabled start_tls_enabled task_failure_notify_enabled to_address updated_at"),
        entry("SYSTEM", "robots", "机器人", "notification_robot_config", "name", "name,type",
                "id created_at enabled name notify_end_time notify_interval_minutes notify_start_time secret type updated_at webhook_url"),
        entry("SYSTEM", "search", "搜索服务", "elasticsearch_config", "name", "name",
                "id api_key buffer_size created_at enabled flush_interval_seconds hosts index_prefix max_retries name password retry_on_timeout timeout updated_at username verify_certs"),
        entry("SYNC", "tasks", "同步任务", "sync_task", "task_name", "task_name,local_path,cloud_path,cloud_account_type,cloud_account_id",
                "id category_code category_filter_enabled category_filter_type category_limit_value category_sort_asc category_sort_field cloud_account_id cloud_account_type cloud_path conflict_strategy created_at cron_expression custom_extensions delete_sync_enabled download_mode download_threads enabled exclude_custom_extensions exclude_file_type_filter exclude_patterns file_type_filter include_patterns keep_cloud_on_local_delete local_path max_file_size min_file_size real_time_sync specific_files status sync_direction sync_frequency task_name updated_at upload_speed_limit execution_mode hash_compare_enabled"),
        entry("SYNC", "templates", "同步模板", "sync_template", "template_name", "template_name",
                "id category_code category_filter_enabled category_filter_type category_limit_value category_sort_asc category_sort_field cloud_account_id cloud_account_type cloud_path conflict_strategy created_at cron_expression custom_extensions delete_sync_enabled description download_mode download_threads exclude_custom_extensions exclude_file_type_filter exclude_patterns file_type_filter include_patterns keep_cloud_on_local_delete local_path max_file_size min_file_size real_time_sync specific_files sync_direction sync_frequency template_name upload_speed_limit hash_compare_enabled"),
        entry("FILE_RULES", "blacklist", "文件黑名单", "file_filter_list", "file_name", "scope,list_type,file_id,base_code,file_name,sync_task_id",
                "id base_code created_at file_id file_name file_path list_type pick_code reason sync_task_id scope match_type site_code enabled"),
        entry("FILE_RULES", "whitelist", "文件白名单", "file_filter_list", "file_name", "scope,list_type,file_id,base_code,file_name,sync_task_id",
                "id base_code created_at file_id file_name file_path list_type pick_code reason sync_task_id scope match_type site_code enabled"),
        entry("FILE_RULES", "rename", "重命名规则", "rename_rule", "name", "name",
                "id add_delete_config case_config created_at ignore_extension mode name numbering_config replace_config updated_at"),
        entry("DUPLICATE", "tasks", "排重任务", "duplicate_task", "task_name", "task_name,cloud_account_type,cloud_account_id",
                "id check_by_code check_by_name check_by_size cloud_account_id cloud_account_type cloud_directories created_at cron_expression custom_regex description fetch_file_details include_suffixes include_types local_directories schedule_enabled status task_name updated_at execution_mode"),
        entry("DOWNLOAD", "accounts", "下载账户", "qbittorrent_account", "name", "name,server_url",
                "id auto_process_excluded created_at default_save_path enabled name password process_excluded_interval_minutes request_delay_ms server_url updated_at username"),
        entry("DOWNLOAD", "terms", "排除词", "qbittorrent_excluded_term", "term", "account_id,term",
                "id account_id created_at description enabled term"),
        entry("EMBY", "accounts", "媒体账户", "emby_account", "name", "name,server_url",
                "id api_key api_key_env created_at enabled name server_url status updated_at"),
        entry("EMBY", "mappings", "媒体库映射", "emby_library_mapping", "library_name", "emby_account_id,library_id",
                "id auto_refresh created_at download_path emby_account_id library_id library_name qb_category qbittorrent_account_id sync_delete updated_at"),
        entry("STRM", "tasks", "视频链接任务", "video_strm_task", "task_name", "task_name,root_path,output_base_path",
                "id cloud_account_id concurrency created_at cron_expression delete_cloud_when_strm_missing delete_strm_when_cloud_missing emby_account_id emby_api_key emby_library_ids emby_refresh_enabled emby_refresh_mode emby_server_url schedule_enabled generate_mode output_base_path playback_failed_seconds probe_enabled probe_interval_minutes realtime_watch_enabled include_sub_directories redirect_base_url redirect_enabled refresh_cron_expression refresh_mode root_path task_name updated_at url_expiry_hours webhook_enabled"),
        entry("ACCESS", "users", "成员映射", "sys_user", "username", "username",
                "id username"),
        entry("ACCESS", "grants", "任务授权", "task_permission", "permission", "task_id,user_id,permission",
                "id created_at permission task_id user_id"),
        entry("CRAWLER", "proxies", "代理", "crawler_proxy", "name", "host,port,type,username",
                "id created_at enabled encrypted_password host name port site_scope type updated_at username"),
        entry("CRAWLER", "sites", "站点", "crawler_site", "name", "code",
                "code adapter base_url created_at enabled name selector_config_json updated_at dedupe_priority remark profile_id proxy_id"),
        entry("CRAWLER", "domains", "域名", "crawler_site_domain", "site_code", "site_code,url,purpose",
                "id site_code url purpose kind priority enabled created_at updated_at"),
        entry("CRAWLER", "types", "站点类型", "crawler_site_type_config", "adapter", "adapter",
                "adapter failure_threshold cooldown_minutes quota_cooldown_minutes updated_at"),
        entry("CRAWLER", "accounts", "站点账户", "crawler_site_account", "label", "site_code,login_name",
                "id backup_url base_url created_at status encrypted_password login_name member_chapters site_code updated_at label priority daily_chapter_limit"),
        entry("CRAWLER", "sessions", "已保存会话", "crawler_session_bundle", "site_code", "site_code,profile_id",
                "id accept_language client_ip_hash created_at domain_scope encrypted_payload expires_at profile_id site_code status timezone updated_at user_agent"),
        entry("CRAWLER", "filters", "采集黑白名单", "file_filter_list", "file_name", "scope,list_type,site_code,match_type,file_id",
                "id base_code created_at file_id file_name file_path list_type pick_code reason sync_task_id scope match_type site_code enabled"),
        entry("CRAWLER", "rules", "采集规则", "crawler_rule", "name", "rule_type,rule_key,name,pattern",
                "id rule_type rule_group name enabled is_regex pattern replacement scope scope_content scope_title timeout_ms rule_key sort_order payload created_at updated_at"),
        entry("CRAWLER", "schedules", "采集计划", "crawler_task", "site_code", "site_code,task_type,cron_expression,request_json",
                "id created_at cron_expression phase request_json schedule_enabled site_code status task_type updated_at proxy_id proxy_mode proxy_name proxy_summary session_profile_id chapter_rate_per_minute content_type task_source"),
        entry("READER", "books", "书源", "crawler_book_source", "name", "book_source_url",
                "id book_source_url name book_source_type enabled enabled_for_reader status version search_url explore_url rule_search rule_book_info rule_toc rule_content header login_url book_url_pattern concurrent_rate rule_json created_at updated_at book_source_group"),
        entry("READER", "rss", "订阅源", "rss_source", "name", "source_url",
                "id source_url name source_json enabled created_at updated_at"),
        entry("READER", "engine", "阅读引擎", "reader_engine_config", "id", "id",
                "id browser_profile_id updated_at"),
        entry("LIBRARY", "tags", "标签", "novel_tag", "name", "normalized_name",
                "id created_at name normalized_name"),
        entry("LIBRARY", "ignore", "去重忽略", "novel_dedupe_ignore", "book_key", "book_key",
                "book_key reason created_at"),
        entry("LIBRARY", "articles", "作品", "novel_article", "title", "site_code,source_id",
                "id author category content_hash content_text cover_url created_at first_seen_at forum_id forum_name intro metadata_json site_code source_id source_updated_at source_url status title updated_at word_count cover_base64 cover_hash cover_mime_type cover_size_bytes porn_rate book_key content_type cover_object_key fetch_mode catalog_fetched_at"),
        entry("LIBRARY", "chapters", "章节", "novel_chapter", "title", "article_id,chapter_no",
                "id article_id chapter_no content_bytes content_hash content_text created_at source_id source_url title updated_at word_count porn_rate audio_url sequence_no source_chapter_no content_type image_object_keys comic_chapter_id content_state volume_source_id volume_no volume_title source_site source_seq chapter_role merged_into_id"),
        entry("LIBRARY", "segments", "正文分段", "novel_content_segment", "title", "article_id,chapter_id,segment_no",
                "id article_id chapter_id content_bytes content_hash content_text created_at segment_no segment_type title updated_at word_count image_object_keys"),
        entry("LIBRARY", "comments", "评论", "novel_comment", "id", "article_id,source_comment_id,floor_no",
                "id article_id author content created_at_source floor_no source_comment_id"),
        entry("LIBRARY", "links", "作品标签", "novel_article_tag", "id", "article_id,tag_id",
                "id article_id source tag_id"),
        entry("LIBRARY", "sources", "作品来源", "novel_article_source", "site_code", "site_code,source_id",
                "site_code source_id article_id"),
        entry("LIBRARY", "origins", "章节来源", "novel_chapter_source", "site_code", "site_code,source_id,chapter_source_id",
                "site_code source_id chapter_source_id chapter_id"),
        entry("READER", "shelf", "在线书架", "novel_online_shelf", "book_name", "book_url",
                "id book_url book_source_id article_id group_name sort_order custom_cover_url use_replace_rule created_at updated_at book_name author cover_base64 cover_mime_type cover_size_bytes cover_hash cover_object_key"),
        entry("PERSONAL", "favorites", "收藏", "novel_article_favorite", "id", "user_id,article_id",
                "id article_id created_at favorited_at user_id"),
        entry("PERSONAL", "progress", "阅读进度", "novel_reading_progress", "id", "user_id,article_id",
                "id article_id chapter_id chapter_no content_hash created_at finished_at last_read_at paragraph_index paragraph_offset progress_percent updated_at user_id"),
        entry("FOLLOW", "settings", "追更设置", "follow_global_config", "id", "id",
                "id default_cron batch_max_duration_minutes max_wait_minutes retry_max retry_backoff_seconds concurrency_limit over_limit_action single_check_timeout_seconds updated_at"),
        entry("FOLLOW", "subscriptions", "追更订阅", "follow_subscription", "id", "article_id",
                "id article_id content_type enabled paused cron_override retry_count created_at updated_at"),
        entry("BACKUP_PLAN", "plans", "备份计划", "backup_plan", "name", "name,account_ref,prefix",
                "id name scope_json account_ref prefix cron_expression zone_id retention_count retry_max enabled next_run")
    );
}
