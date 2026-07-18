package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.dto.RenameRuleDTO;
import com.synccloud.filesync.entity.RenameRule;
import com.synccloud.filesync.repository.RenameRuleRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.stream.Collectors;

/**
 * 重命名规则服务层
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RenameRuleService {
    
    private final RenameRuleRepository renameRuleRepository;
    private final ObjectMapper objectMapper;
    
    /**
     * 获取所有规则
     */
    public List<RenameRuleDTO> getAllRules() {
        return renameRuleRepository.findAllByOrderByCreatedAtDesc()
                .stream()
                .map(this::convertToDTO)
                .collect(Collectors.toList());
    }
    
    /**
     * 根据ID获取规则
     */
    public RenameRuleDTO getRuleById(Long id) {
        return renameRuleRepository.findById(id)
                .map(this::convertToDTO)
                .orElse(null);
    }
    
    /**
     * 创建规则
     */
    @Transactional
    public RenameRuleDTO createRule(RenameRuleDTO dto) {
        try {
            RenameRule rule = convertToEntity(dto);
            RenameRule saved = renameRuleRepository.save(rule);
            log.info("创建重命名规则成功：id={}, name={}", saved.getId(), saved.getName());
            return convertToDTO(saved);
        } catch (Exception e) {
            log.error("创建重命名规则失败：{}", e.getMessage(), e);
            throw new RuntimeException("创建规则失败：" + e.getMessage());
        }
    }
    
    /**
     * 更新规则
     */
    @Transactional
    public RenameRuleDTO updateRule(Long id, RenameRuleDTO dto) {
        RenameRule rule = renameRuleRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("规则不存在：" + id));
        
        try {
            rule.setName(dto.getName());
            rule.setIgnoreExtension(dto.getIgnoreExtension());
            
            // 支持新格式（多规则）和旧格式（单规则）
            if (dto.getRules() != null && !dto.getRules().isEmpty()) {
                // 新格式：保存多规则列表
                rule.setMode("multi");
                rule.setReplaceConfig(objectMapper.writeValueAsString(dto.getRules()));
                rule.setAddDeleteConfig(null);
                rule.setNumberingConfig(null);
                rule.setCaseConfig(null);
            } else {
                // 旧格式：兼容单个规则
                rule.setMode(dto.getMode());
                rule.setReplaceConfig(objectMapper.writeValueAsString(dto.getReplaceConfig()));
                rule.setAddDeleteConfig(objectMapper.writeValueAsString(dto.getAddDeleteConfig()));
                rule.setNumberingConfig(objectMapper.writeValueAsString(dto.getNumberingConfig()));
                rule.setCaseConfig(objectMapper.writeValueAsString(dto.getCaseConfig()));
            }
            
            RenameRule saved = renameRuleRepository.save(rule);
            log.info("更新重命名规则成功：id={}, name={}", saved.getId(), saved.getName());
            return convertToDTO(saved);
        } catch (Exception e) {
            log.error("更新重命名规则失败：{}", e.getMessage(), e);
            throw new RuntimeException("更新规则失败：" + e.getMessage());
        }
    }
    
    /**
     * 删除规则
     */
    @Transactional
    public void deleteRule(Long id) {
        if (!renameRuleRepository.existsById(id)) {
            throw new RuntimeException("规则不存在: " + id);
        }
        renameRuleRepository.deleteById(id);
        log.info("删除重命名规则成功: id={}", id);
    }
    
    /**
     * 搜索规则
     */
    public List<RenameRuleDTO> searchRules(String keyword) {
        return renameRuleRepository.findByNameContainingIgnoreCase(keyword)
                .stream()
                .map(this::convertToDTO)
                .collect(Collectors.toList());
    }
    
    /**
     * 实体转 DTO
     */
    private RenameRuleDTO convertToDTO(RenameRule rule) {
        try {
            RenameRuleDTO dto = new RenameRuleDTO();
            dto.setId(rule.getId());
            dto.setName(rule.getName());
            dto.setMode(rule.getMode());
            dto.setIgnoreExtension(rule.getIgnoreExtension());
            dto.setCreatedAt(rule.getCreatedAt());
            dto.setUpdatedAt(rule.getUpdatedAt());
            
            // 检查是否为多规则格式（新格式）
            if ("multi".equals(rule.getMode()) && rule.getReplaceConfig() != null) {
                // 新格式：从 replace_config 字段读取多规则列表
                dto.setRules(objectMapper.readValue(
                    rule.getReplaceConfig(), 
                    new com.fasterxml.jackson.core.type.TypeReference<List<RenameRuleDTO.RuleItem>>() {}
                ));
            } else {
                // 旧格式：JSON 字符串转对象
                if (rule.getReplaceConfig() != null) {
                    dto.setReplaceConfig(objectMapper.readValue(rule.getReplaceConfig(), RenameRuleDTO.ReplaceConfig.class));
                }
                if (rule.getAddDeleteConfig() != null) {
                    dto.setAddDeleteConfig(objectMapper.readValue(rule.getAddDeleteConfig(), RenameRuleDTO.AddDeleteConfig.class));
                }
                if (rule.getNumberingConfig() != null) {
                    dto.setNumberingConfig(objectMapper.readValue(rule.getNumberingConfig(), RenameRuleDTO.NumberingConfig.class));
                }
                if (rule.getCaseConfig() != null) {
                    dto.setCaseConfig(objectMapper.readValue(rule.getCaseConfig(), RenameRuleDTO.CaseConfig.class));
                }
            }
            
            return dto;
        } catch (Exception e) {
            log.error("转换规则 DTO 失败：{}", e.getMessage(), e);
            throw new RuntimeException("转换规则失败");
        }
    }
    
    /**
     * DTO 转实体
     */
    private RenameRule convertToEntity(RenameRuleDTO dto) throws Exception {
        RenameRule rule = new RenameRule();
        rule.setName(dto.getName());
        rule.setIgnoreExtension(dto.getIgnoreExtension());
        
        // 支持新格式（多规则）和旧格式（单规则）
        if (dto.getRules() != null && !dto.getRules().isEmpty()) {
            // 新格式：保存多规则列表到 replace_config 字段
            rule.setMode("multi");
            rule.setReplaceConfig(objectMapper.writeValueAsString(dto.getRules()));
            rule.setAddDeleteConfig(null);
            rule.setNumberingConfig(null);
            rule.setCaseConfig(null);
        } else {
            // 旧格式：兼容单个规则
            rule.setMode(dto.getMode());
            if (dto.getReplaceConfig() != null) {
                rule.setReplaceConfig(objectMapper.writeValueAsString(dto.getReplaceConfig()));
            }
            if (dto.getAddDeleteConfig() != null) {
                rule.setAddDeleteConfig(objectMapper.writeValueAsString(dto.getAddDeleteConfig()));
            }
            if (dto.getNumberingConfig() != null) {
                rule.setNumberingConfig(objectMapper.writeValueAsString(dto.getNumberingConfig()));
            }
            if (dto.getCaseConfig() != null) {
                rule.setCaseConfig(objectMapper.writeValueAsString(dto.getCaseConfig()));
            }
        }
        
        return rule;
    }
}
