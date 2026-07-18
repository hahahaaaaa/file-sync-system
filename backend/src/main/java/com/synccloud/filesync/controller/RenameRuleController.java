package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.dto.RenameRuleDTO;
import com.synccloud.filesync.service.RenameRuleService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 重命名规则管理接口
 */
@Slf4j
@RestController
@RequestMapping("/rename-rules")
@RequiredArgsConstructor
public class RenameRuleController {
    
    private final RenameRuleService renameRuleService;
    
    /**
     * 获取所有规则
     */
    @GetMapping
    public ApiResponse<List<RenameRuleDTO>> getAllRules() {
        try {
            List<RenameRuleDTO> rules = renameRuleService.getAllRules();
            return ApiResponse.success(rules);
        } catch (Exception e) {
            log.error("获取重命名规则失败: {}", e.getMessage(), e);
            return ApiResponse.error("获取规则失败: " + e.getMessage());
        }
    }
    
    /**
     * 根据ID获取规则
     */
    @GetMapping("/{id}")
    public ApiResponse<RenameRuleDTO> getRuleById(@PathVariable Long id) {
        try {
            RenameRuleDTO rule = renameRuleService.getRuleById(id);
            if (rule == null) {
                return ApiResponse.error("规则不存在");
            }
            return ApiResponse.success(rule);
        } catch (Exception e) {
            log.error("获取重命名规则失败: {}", e.getMessage(), e);
            return ApiResponse.error("获取规则失败: " + e.getMessage());
        }
    }
    
    /**
     * 创建规则
     */
    @PostMapping
    public ApiResponse<RenameRuleDTO> createRule(@RequestBody RenameRuleDTO dto) {
        try {
            if (dto.getName() == null || dto.getName().trim().isEmpty()) {
                return ApiResponse.error("规则名称不能为空");
            }
            RenameRuleDTO created = renameRuleService.createRule(dto);
            return ApiResponse.success("创建成功", created);
        } catch (Exception e) {
            log.error("创建重命名规则失败: {}", e.getMessage(), e);
            return ApiResponse.error("创建失败: " + e.getMessage());
        }
    }
    
    /**
     * 更新规则
     */
    @PutMapping("/{id}")
    public ApiResponse<RenameRuleDTO> updateRule(@PathVariable Long id, @RequestBody RenameRuleDTO dto) {
        try {
            RenameRuleDTO updated = renameRuleService.updateRule(id, dto);
            return ApiResponse.success("更新成功", updated);
        } catch (Exception e) {
            log.error("更新重命名规则失败: {}", e.getMessage(), e);
            return ApiResponse.error("更新失败: " + e.getMessage());
        }
    }
    
    /**
     * 删除规则
     */
    @DeleteMapping("/{id}")
    public ApiResponse<Void> deleteRule(@PathVariable Long id) {
        try {
            renameRuleService.deleteRule(id);
            return ApiResponse.success("删除成功", null);
        } catch (Exception e) {
            log.error("删除重命名规则失败: {}", e.getMessage(), e);
            return ApiResponse.error("删除失败: " + e.getMessage());
        }
    }
    
    /**
     * 搜索规则
     */
    @GetMapping("/search")
    public ApiResponse<List<RenameRuleDTO>> searchRules(@RequestParam String keyword) {
        try {
            List<RenameRuleDTO> rules = renameRuleService.searchRules(keyword);
            return ApiResponse.success(rules);
        } catch (Exception e) {
            log.error("搜索重命名规则失败: {}", e.getMessage(), e);
            return ApiResponse.error("搜索失败: " + e.getMessage());
        }
    }
}
