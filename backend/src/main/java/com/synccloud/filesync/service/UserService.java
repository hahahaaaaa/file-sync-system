package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.TaskPermission;
import com.synccloud.filesync.entity.User;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.TaskPermissionRepository;
import com.synccloud.filesync.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

/**
 * 用户管理服务（最小化方案）
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserService {

    private final UserRepository userRepository;
    private final TaskPermissionRepository permissionRepository;

    public Optional<User> findByUsername(String username) {
        return userRepository.findByUsername(username);
    }

    public boolean authenticate(String username, String password) {
        return userRepository.findByUsername(username)
                .filter(u -> u.getEnabled())
                .map(u -> hashPassword(password).equals(u.getPasswordHash()))
                .orElse(false);
    }

    @Transactional
    public User createUser(String username, String password, User.Role role) {
        if (userRepository.existsByUsername(username)) {
            throw new BusinessException("用户名已存在: " + username);
        }
        User user = User.builder()
                .username(username)
                .passwordHash(hashPassword(password))
                .role(role != null ? role : User.Role.USER)
                .enabled(true)
                .build();
        user = userRepository.save(user);
        log.info("创建用户: {}", username);
        return user;
    }

    @Transactional
    public void changePassword(Long userId, String oldPassword, String newPassword) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException("用户不存在"));
        if (!hashPassword(oldPassword).equals(user.getPasswordHash())) {
            throw new BusinessException("原密码不正确");
        }
        user.setPasswordHash(hashPassword(newPassword));
        userRepository.save(user);
        log.info("用户 {} 修改密码", user.getUsername());
    }

    @Transactional
    public void grantPermission(Long userId, Long taskId, TaskPermission.Permission permission) {
        if (permissionRepository.existsByUserIdAndTaskIdAndPermission(userId, taskId, permission)) {
            return;
        }
        TaskPermission tp = TaskPermission.builder()
                .userId(userId)
                .taskId(taskId)
                .permission(permission)
                .build();
        permissionRepository.save(tp);
    }

    @Transactional
    public void revokePermission(Long userId, Long taskId, TaskPermission.Permission permission) {
        permissionRepository.findAll().stream()
                .filter(p -> p.getUserId().equals(userId) && p.getTaskId().equals(taskId) && p.getPermission() == permission)
                .findFirst()
                .ifPresent(p -> permissionRepository.delete(p));
    }

    public boolean hasPermission(Long userId, Long taskId, TaskPermission.Permission permission) {
        User user = userRepository.findById(userId).orElse(null);
        if (user != null && user.getRole() == User.Role.ADMIN) {
            return true; // Admin has all permissions
        }
        return permissionRepository.existsByUserIdAndTaskIdAndPermission(userId, taskId, permission);
    }

    public List<TaskPermission> getUserPermissions(Long userId) {
        return permissionRepository.findByUserId(userId);
    }

    public List<User> listUsers() {
        return userRepository.findByEnabledTrue();
    }

    @Transactional
    public void deleteUser(Long userId) {
        permissionRepository.deleteByUserIdAndTaskId(userId, null);
        permissionRepository.findByUserId(userId).forEach(permissionRepository::delete);
        userRepository.deleteById(userId);
    }

    private String hashPassword(String password) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(password.getBytes());
            return Base64.getEncoder().encodeToString(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("密码哈希算法不可用", e);
        }
    }
}
