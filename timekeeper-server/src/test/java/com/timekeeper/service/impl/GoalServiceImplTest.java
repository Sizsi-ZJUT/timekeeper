package com.timekeeper.service.impl;

import com.timekeeper.dto.response.GoalProgressResponse;
import com.timekeeper.entity.Goal;
import com.timekeeper.entity.Record;
import com.timekeeper.repository.GoalRepository;
import com.timekeeper.repository.RecordRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * GoalServiceImpl 单元测试
 */
@ExtendWith(MockitoExtension.class)
class GoalServiceImplTest {

    @Mock
    private GoalRepository goalRepository;

    @Mock
    private RecordRepository recordRepository;

    @InjectMocks
    private GoalServiceImpl goalService;

    @Test
    @DisplayName("listByUser 应返回仓库查询出的目标列表")
    void listByUserReturnsGoals() {
        Goal g = buildGoal(1L, 100L, null, "daily", 2.0, 7200);
        when(goalRepository.findByUserId(100L)).thenReturn(List.of(g));

        List<Goal> result = goalService.listByUser(100L);

        assertEquals(1, result.size());
        assertEquals(1L, result.get(0).getId());
    }

    @Test
    @DisplayName("add 应将目标小时数正确换算为秒数并保存")
    void addConvertsHoursToSecondsAndSaves() {
        when(goalRepository.save(any(Goal.class))).thenAnswer(inv -> inv.getArgument(0));

        Goal saved = goalService.add(100L, 10L, "daily", 1.5);

        assertEquals(100L, saved.getUserId());
        assertEquals(10L, saved.getCategoryId());
        assertEquals("daily", saved.getPeriod());
        assertEquals(1.5, saved.getTargetHours());
        assertEquals(5400, saved.getTargetSeconds());
        verify(goalRepository).save(any(Goal.class));
    }

    @Test
    @DisplayName("update 仅覆盖非空字段并保留原值")
    void updateOnlyOverridesNonNullFields() {
        Goal existing = buildGoal(1L, 100L, 10L, "daily", 2.0, 7200);
        when(goalRepository.findById(1L)).thenReturn(Optional.of(existing));
        when(goalRepository.save(any(Goal.class))).thenAnswer(inv -> inv.getArgument(0));

        Goal updated = goalService.update(1L, 100L, null, "weekly", 5.0);

        assertEquals(10L, updated.getCategoryId());
        assertEquals("weekly", updated.getPeriod());
        assertEquals(5.0, updated.getTargetHours());
        assertEquals(18000, updated.getTargetSeconds());
    }

    @Test
    @DisplayName("update 目标不存在或越权时应抛出异常且不保存")
    void updateThrowsWhenNotFoundOrUnauthorized() {
        when(goalRepository.findById(99L)).thenReturn(Optional.empty());
        assertThrows(RuntimeException.class,
                () -> goalService.update(99L, 100L, 1L, "daily", 1.0));

        Goal otherUserGoal = buildGoal(2L, 200L, 1L, "daily", 1.0, 3600);
        when(goalRepository.findById(2L)).thenReturn(Optional.of(otherUserGoal));
        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> goalService.update(2L, 100L, 1L, "daily", 2.0));
        assertEquals("无权操作", ex.getMessage());

        verify(goalRepository, never()).save(any());
    }

    @Test
    @DisplayName("delete 正常删除本人目标，越权或不存在时抛异常")
    void deleteChecksOwnership() {
        Goal ownGoal = buildGoal(1L, 100L, null, "daily", 1.0, 3600);
        when(goalRepository.findById(1L)).thenReturn(Optional.of(ownGoal));
        goalService.delete(1L, 100L);
        verify(goalRepository).delete(ownGoal);

        Goal otherGoal = buildGoal(2L, 200L, null, "daily", 1.0, 3600);
        when(goalRepository.findById(2L)).thenReturn(Optional.of(otherGoal));
        RuntimeException ex = assertThrows(RuntimeException.class, () -> goalService.delete(2L, 100L));
        assertEquals("无权操作", ex.getMessage());
        verify(goalRepository, never()).delete(otherGoal);
    }

    @Test
    @DisplayName("getProgress 每日全分类目标应汇总当日全部记录")
    void getProgressDailyAllCategories() {
        Goal goal = buildGoal(1L, 100L, null, "daily", 2.0, 7200);
        when(goalRepository.findById(1L)).thenReturn(Optional.of(goal));
        when(recordRepository.findByUserIdAndDateRange(eq(100L), any(), any()))
                .thenReturn(List.of(buildRecord(10L, 1800), buildRecord(null, 1800)));

        GoalProgressResponse progress = goalService.getProgress(1L, 100L);

        assertEquals(3600L, progress.getCurrentSeconds());
        assertEquals(7200, progress.getTargetSeconds());
        assertEquals(50, progress.getPercentage());

        // 校验查询时间区间为 [今日 00:00, 明日 00:00)
        ArgumentCaptor<LocalDateTime> startCap = ArgumentCaptor.forClass(LocalDateTime.class);
        ArgumentCaptor<LocalDateTime> endCap = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(recordRepository).findByUserIdAndDateRange(eq(100L), startCap.capture(), endCap.capture());
        LocalDate today = LocalDate.now();
        assertEquals(today.atStartOfDay(), startCap.getValue());
        assertEquals(today.plusDays(1).atStartOfDay(), endCap.getValue());
    }

    @Test
    @DisplayName("getProgress 每周分类目标应按周一至下周一查询并忽略其他及 null 分类记录")
    void getProgressWeeklySpecificCategoryHandlesNullRecordCategory() {
        Goal goal = buildGoal(2L, 100L, 10L, "weekly", 1.0, 3600);
        when(goalRepository.findById(2L)).thenReturn(Optional.of(goal));
        // 包含一条 categoryId 为 null 的未分类记录，验证不会触发 NullPointerException
        when(recordRepository.findByUserIdAndDateRange(eq(100L), any(), any()))
                .thenReturn(List.of(
                        buildRecord(10L, 1200),
                        buildRecord(20L, 3000),
                        buildRecord(null, 900)
                ));

        GoalProgressResponse progress = goalService.getProgress(2L, 100L);

        assertEquals(1200L, progress.getCurrentSeconds());
        assertEquals(3600, progress.getTargetSeconds());
        assertEquals(33, progress.getPercentage());

        ArgumentCaptor<LocalDateTime> startCap = ArgumentCaptor.forClass(LocalDateTime.class);
        ArgumentCaptor<LocalDateTime> endCap = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(recordRepository).findByUserIdAndDateRange(eq(100L), startCap.capture(), endCap.capture());
        LocalDate monday = LocalDate.now().with(DayOfWeek.MONDAY);
        assertEquals(monday.atStartOfDay(), startCap.getValue());
        assertEquals(monday.plusDays(7).atStartOfDay(), endCap.getValue());
    }

    @Test
    @DisplayName("getProgress 超额完成时百分比封顶 100，目标秒数为 0 时防止除零返回 0")
    void getProgressCapsPercentageAndGuardsZeroTarget() {
        Goal overGoal = buildGoal(3L, 100L, null, "daily", 1.0, 3600);
        when(goalRepository.findById(3L)).thenReturn(Optional.of(overGoal));
        when(recordRepository.findByUserIdAndDateRange(eq(100L), any(), any()))
                .thenReturn(List.of(buildRecord(1L, 5400)));

        GoalProgressResponse capped = goalService.getProgress(3L, 100L);
        assertEquals(5400L, capped.getCurrentSeconds());
        assertEquals(100, capped.getPercentage());

        Goal zeroGoal = buildGoal(4L, 100L, null, "daily", 0.0, 0);
        when(goalRepository.findById(4L)).thenReturn(Optional.of(zeroGoal));

        GoalProgressResponse zeroResp = goalService.getProgress(4L, 100L);
        assertEquals(0, zeroResp.getPercentage());
    }

    @Test
    @DisplayName("getProgress 目标不存在或越权访问时应抛出异常")
    void getProgressThrowsWhenNotFoundOrUnauthorized() {
        when(goalRepository.findById(404L)).thenReturn(Optional.empty());
        assertThrows(RuntimeException.class, () -> goalService.getProgress(404L, 100L));

        Goal otherGoal = buildGoal(5L, 200L, null, "daily", 1.0, 3600);
        when(goalRepository.findById(5L)).thenReturn(Optional.of(otherGoal));
        RuntimeException ex = assertThrows(RuntimeException.class, () -> goalService.getProgress(5L, 100L));
        assertEquals("无权操作", ex.getMessage());
    }

    private Goal buildGoal(Long id, Long userId, Long categoryId, String period,
                           Double targetHours, Integer targetSeconds) {
        Goal goal = new Goal();
        goal.setId(id);
        goal.setUserId(userId);
        goal.setCategoryId(categoryId);
        goal.setPeriod(period);
        goal.setTargetHours(targetHours);
        goal.setTargetSeconds(targetSeconds);
        return goal;
    }

    private Record buildRecord(Long categoryId, int durationSeconds) {
        Record r = new Record();
        r.setCategoryId(categoryId);
        r.setDurationSeconds(durationSeconds);
        return r;
    }
}
