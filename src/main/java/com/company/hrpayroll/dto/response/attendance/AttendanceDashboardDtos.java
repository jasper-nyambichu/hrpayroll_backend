package com.company.hrpayroll.dto.response.attendance;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** Response shapes for the ADMIN / SUPER_ADMIN / branch attendance dashboards. */
public final class AttendanceDashboardDtos {

    private AttendanceDashboardDtos() {}

    // An agent's own active employees today: how many there are, reported at all, and still clocked in.
    public record AgentToday(int employees, int reported, int currentlyIn) {}

    /**
     * One agent's day across every branch where their employees work, as the Admin sees a branch: the counts
     * (on site, checked out, not yet in, off, rate), a line per branch, everyone the agent supplies (so nobody is
     * missed, with whether they are off), and each attendance record of the day with its breaks.
     */
    public record AgentDay(
            LocalDate date,
            LocalDateTime generatedAt,
            int employees,
            int expected,
            int reported,
            int currentlyIn,
            int clockedOut,
            int notYetIn,
            int offToday,
            int attendanceRatePercent,
            List<AgentDayBranch> branches,
            List<AgentDayEmployee> people,
            List<RecordItem> records
    ) {}

    public record AgentDayBranch(Long branchId, String branchName, int employees, int currentlyIn, int clockedOut,
                                 int notYetIn, int offToday) {}

    public record AgentDayEmployee(Long employeeId, String fullName, String employeeNumber, String position,
                                   Long branchId, String branchName, boolean off) {}

    public record DashboardSummary(
            LocalDate date,
            LocalDateTime generatedAt,
            int expectedEmployees,
            int reported,
            int currentlyIn,
            int clockedOut,
            int notYetIn,
            int offToday,
            int attendanceRatePercent,
            int devicesTotal,
            int devicesOnline,
            List<BranchSummary> branches
    ) {}

    public record BranchSummary(
            Long branchId,
            String branchName,
            String branchCode,
            int expected,
            int reported,
            int currentlyIn,
            int clockedOut,
            int notYetIn,
            int offToday,
            int attendanceRatePercent,
            LocalDateTime lastActivityAt,
            String deviceStatus,            // ONLINE | OFFLINE | NO_DEVICE
            LocalDateTime deviceLastSyncAt
    ) {}

    public record ActivityItem(
            Long attendanceId,
            Long employeeId,
            String employeeName,
            String employeeNumber,
            Long branchId,
            String branchName,
            String type,                    // CLOCK_IN | CLOCK_OUT
            LocalDateTime occurredAt,
            String source
    ) {}

    public record RecordItem(
            Long id,
            Long employeeId,
            String employeeName,
            String employeeNumber,
            String position,
            Long branchId,
            String branchName,
            LocalDate attendanceDate,
            LocalDateTime clockIn,
            LocalDateTime clockOut,
            Double hoursWorked,
            String status,                  // IN_PROGRESS | COMPLETED
            String source,
            List<CheckoutItem> checkouts
    ) {}

    public record CheckoutItem(
            Long id,
            String type,                    // LUNCH | EMERGENCY
            LocalDateTime checkedOutAt,
            LocalDateTime expectedBackAt,
            LocalDateTime checkedInAt,
            String returnStatus,            // OUT | ON_TIME | LATE | RETURNED (back, with no time limit)
            Integer minutesLate,
            String reason
    ) {}

    public record DeviceItem(
            Long id,
            Long branchId,
            String branchName,
            String deviceSerial,
            String status,
            LocalDateTime lastSyncAt,
            boolean online,
            LocalDateTime lastSeenAt,       // the PC's last report
            Boolean readerConnected,        // null: this PC has never reported (older app)
            LocalDateTime readerChangedAt,
            String appVersion,
            Integer pendingScans
    ) {}

    public record SyncFailureItem(
            Long id,
            LocalDateTime createdAt,
            String eventId,
            String deviceSerial,
            Long employeeId,
            String employeeName,
            String reason
    ) {}
}