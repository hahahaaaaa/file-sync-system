package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.dto.CrawlerAdapterReportRequest;
import com.synccloud.filesync.dto.CrawlerQuotaReleaseRequest;
import com.synccloud.filesync.dto.CrawlerQuotaReserveRequest;
import com.synccloud.filesync.dto.CrawlerSiteRequest;
import com.synccloud.filesync.dto.CrawlerUsageReportRequest;
import com.synccloud.filesync.entity.CrawlerSiteDomain;
import com.synccloud.filesync.entity.CrawlerSiteTypeConfig;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.service.CrawlerAdapterRegistryService;
import com.synccloud.filesync.service.ChapterQuotaAttemptService;
import com.synccloud.filesync.service.CrawlerSiteDomainService;
import com.synccloud.filesync.service.CrawlerSiteService;
import com.synccloud.filesync.service.CrawlerSiteTypeConfigService;
import com.synccloud.filesync.service.CrawlerSiteUsageService;
import com.synccloud.filesync.service.UaaAccountScheduleService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/crawler")
@RequiredArgsConstructor
public class CrawlerSiteController {
    private final ChapterQuotaAttemptService attempts;
    private final CrawlerSiteService siteService;
    private final CrawlerSiteDomainService domainService;
    private final CrawlerSiteTypeConfigService typeConfigService;
    private final CrawlerAdapterRegistryService adapterRegistryService;
    private final CrawlerSiteUsageService usageService;
    private final UaaAccountScheduleService schedules;

    @GetMapping("/account-schedules")
    public ApiResponse<Map<Long, UaaAccountScheduleService.Snapshot>> accountSchedules(@RequestParam List<Long> ids) {
        return ApiResponse.success(schedules.list(ids));
    }

    @GetMapping("/sites")
    public ApiResponse<List<Map<String, Object>>> listSites() {
        return ApiResponse.success(siteService.list());
    }

    @GetMapping("/sites/{code}")
    public ApiResponse<Map<String, Object>> getSite(@PathVariable String code) {
        return ApiResponse.success(siteService.get(code));
    }

    @PostMapping("/sites")
    public ApiResponse<Map<String, Object>> createSite(@RequestBody CrawlerSiteRequest request) {
        return ApiResponse.success(siteService.create(request));
    }

    @PutMapping("/sites/{code}")
    public ApiResponse<Map<String, Object>> updateSite(@PathVariable String code,
                                                       @RequestBody CrawlerSiteRequest request) {
        return ApiResponse.success(siteService.update(code, request));
    }

    @DeleteMapping("/sites/{code}")
    public ApiResponse<Void> deleteSite(@PathVariable String code) {
        siteService.delete(code);
        return ApiResponse.success(null);
    }

    @PostMapping("/sites/{code}/verify")
    public ApiResponse<Map<String, Object>> verifySite(@PathVariable String code) {
        return ApiResponse.success(siteService.verify(code));
    }

    @GetMapping("/site-domains")
    public ApiResponse<List<CrawlerSiteDomain>> listDomains(@RequestParam(required = false) String siteCode,
                                                            @RequestParam(required = false) String purpose) {
        return ApiResponse.success(domainService.list(siteCode, purpose));
    }

    @PostMapping("/site-domains")
    public ApiResponse<CrawlerSiteDomain> createDomain(@RequestBody CrawlerSiteDomain request) {
        return ApiResponse.success(domainService.create(request));
    }

    @PutMapping("/site-domains/{id}")
    public ApiResponse<CrawlerSiteDomain> updateDomain(@PathVariable Long id,
                                                       @RequestBody CrawlerSiteDomain request) {
        return ApiResponse.success(domainService.update(id, request));
    }

    @DeleteMapping("/site-domains/{id}")
    public ApiResponse<Void> deleteDomain(@PathVariable Long id,
                                          @RequestParam(defaultValue = "false") boolean force) {
        domainService.delete(id, force);
        return ApiResponse.success(null);
    }

    @GetMapping("/site-type-configs")
    public ApiResponse<List<Map<String, Object>>> listTypeConfigs() {
        return ApiResponse.success(typeConfigService.list());
    }

    @GetMapping("/site-type-configs/{adapter}")
    public ApiResponse<Map<String, Object>> getTypeConfig(@PathVariable String adapter) {
        return ApiResponse.success(typeConfigService.get(adapter));
    }

    @PutMapping("/site-type-configs/{adapter}")
    public ApiResponse<Map<String, Object>> updateTypeConfig(@PathVariable String adapter,
                                                             @RequestBody CrawlerSiteTypeConfig request) {
        return ApiResponse.success(typeConfigService.update(adapter, request));
    }

    @GetMapping("/adapters")
    public ApiResponse<List<Map<String, Object>>> listAdapters() {
        return ApiResponse.success(adapterRegistryService.list());
    }

    @PostMapping("/internal/adapters")
    public ApiResponse<List<Map<String, Object>>> reportAdapters(@RequestBody CrawlerAdapterReportRequest request) {
        return ApiResponse.success(adapterRegistryService.report(request));
    }

    @GetMapping("/internal/sites/{siteCode}")
    public ApiResponse<Map<String, Object>> internalSite(@PathVariable String siteCode,
                                                         @RequestParam(required = false) Boolean memberChapters) {
        return ApiResponse.success(siteService.getForWorker(siteCode, memberChapters));
    }

    @PostMapping("/internal/site-usage/report")
    public ApiResponse<Void> reportUsage(@RequestBody CrawlerUsageReportRequest request) {
        usageService.report(request);
        return ApiResponse.success(null);
    }

    /** 逐章额度预留：worker 每读一章正文前调用，返回 allowed 表示是否可继续。 */
    @PostMapping("/internal/site-usage/reserve")
    public ApiResponse<Map<String, Object>> reserveQuota(@RequestBody CrawlerQuotaReserveRequest request) {
        if (request.getAccountId() == null) {
            throw new BusinessException("accountId 不能为空");
        }
        return ApiResponse.success(attempts.reserve(request.getAccountId(), request.getTaskId(), request.getAttemptId()).toMap());
    }

    /** 额度退回：没拿到有效正文时调用。 */
    @PostMapping("/internal/site-usage/release")
    public ApiResponse<Void> releaseQuota(@RequestBody CrawlerQuotaReleaseRequest request) {
        if (request.getAccountId() != null) {
            attempts.release(request.getAccountId(), request.getAttemptId());
        }
        return ApiResponse.success(null);
    }
}
