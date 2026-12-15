// service/settlement/AgentSettlementCalculator.java
package com.company.hrpayroll.service.settlement;

import com.company.hrpayroll.entity.agent.Agent;
import com.company.hrpayroll.entity.agent.ChargeType;
import com.company.hrpayroll.entity.company.CompanySettings;
import com.company.hrpayroll.service.damage.DamageService;
import com.company.hrpayroll.service.loan.LoanService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The payment formula, and nothing else — no database and no state changes:
 *
 *   pay      = employee's monthly salary / 30 x days paid (days worked + off days); 30 days or a whole shorter month = salary
 *   subtotal = pay + PAYE + NSSF + NITA + agent fee
 *   VAT      = subtotal x VAT rate
 *   payable  = subtotal + VAT - loans - damages - advances
 *
 * VAT is charged before loans, damages and advances come off. An advance can never take the
 * payable amount below zero; whatever does not fit stays outstanding for the next period.
 */
@Component
@RequiredArgsConstructor
public class AgentSettlementCalculator {

    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private final StatutoryDeductionCalculator statutoryDeductionCalculator;

    /** One employee's share of the settlement, with the loans and damages it actually took. */
    public record EmployeeLine(
            int daysWorked,
            int offDaysPaid,
            BigDecimal monthlySalary,
            BigDecimal dailyRate,
            BigDecimal pay,
            BigDecimal paye,
            BigDecimal nssf,
            BigDecimal nita,
            List<LoanService.LoanDeductionResult> loans,
            List<DamageService.DamageDeductionResult> damages
    ) {
        public BigDecimal loanTotal() {
            return loans.stream().map(LoanService.LoanDeductionResult::installmentAmount)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
        }

        public BigDecimal damageTotal() {
            return damages.stream().map(DamageService.DamageDeductionResult::amount)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
        }

        // The employee's net pay: their pay less the loans and damages taken. PAYE, NSSF and NITA are not part of
        // it; they are added to the agent's invoice (with the agent fee and VAT), and the agent pays them over.
        public BigDecimal amountDue() {
            return pay.subtract(loanTotal()).subtract(damageTotal()).max(BigDecimal.ZERO);
        }

        public int daysPaid() {
            return daysWorked + offDaysPaid;
        }
    }

    public record Totals(
            int daysWorked,
            BigDecimal daysPay,
            BigDecimal paye,
            BigDecimal nssf,
            BigDecimal nita,
            BigDecimal agentFee,
            BigDecimal vatRate,
            BigDecimal vat,
            BigDecimal loans,
            BigDecimal damages,
            BigDecimal advance,
            BigDecimal payable
    ) {}

    // Loans and damages share the deduction ceiling, loans first. A damage is taken whole or not at
    // all: one that does not fit waits for the next period.
    //
    // Pay is the employee's own monthly salary (recorded when they were added), for the days paid: the days they
    // worked plus their off days, at salary / 30 a day. A whole month at work pays the whole salary; an employee
    // without a recorded salary is paid nothing and the preview says so.
    /** Every month is paid on 30 days: daily rate = monthly salary / 30. */
    public static final BigDecimal DAYS_IN_PAY_MONTH = BigDecimal.valueOf(30);

    public EmployeeLine calculateEmployee(
            CompanySettings settings,
            BigDecimal monthlySalary,
            int daysWorked,
            int offDaysPaid,
            int daysInMonth,
            int periodDays,
            List<LoanService.LoanDeductionResult> dueLoans,
            List<DamageService.DamageDeductionResult> approvedDamages
    ) {
        BigDecimal salary = monthlySalary != null ? monthlySalary : BigDecimal.ZERO;
        int worked = Math.min(daysWorked, periodDays);
        int off = Math.max(0, Math.min(offDaysPaid, periodDays - worked));
        // A day is always a thirtieth of the monthly salary (12,000 a month is 400.00 a day), whatever the length
        // of the month. A whole month paid is exactly the salary: 30 days or more in a 31-day month, or every day of
        // February, never more than the salary.
        BigDecimal dailyRate = salary.divide(DAYS_IN_PAY_MONTH, 2, RoundingMode.HALF_UP);
        int paid = worked + off;
        BigDecimal pay = paid >= Math.min(DAYS_IN_PAY_MONTH.intValue(), Math.max(daysInMonth, 1))
                ? salary.setScale(2, RoundingMode.HALF_UP)
                : salary.multiply(BigDecimal.valueOf(paid)).divide(DAYS_IN_PAY_MONTH, 2, RoundingMode.HALF_UP);

        BigDecimal nssf = statutoryDeductionCalculator.calculateConfigured(pay, settings.getNssfMode(), settings.getNssfValue());
        BigDecimal paye = statutoryDeductionCalculator.calculatePaye(pay, nssf, BigDecimal.ZERO, BigDecimal.ZERO);
        BigDecimal nita = pay.compareTo(BigDecimal.ZERO) > 0 ? statutoryDeductionCalculator.calculateNita() : BigDecimal.ZERO;

        BigDecimal remaining = pay.multiply(settings.getDeductionCeilingPercent()).divide(HUNDRED, 2, RoundingMode.HALF_UP);

        List<LoanService.LoanDeductionResult> loans = new ArrayList<>();
        for (LoanService.LoanDeductionResult due : dueLoans) {
            BigDecimal amount = due.installmentAmount().min(remaining);
            if (amount.compareTo(BigDecimal.ZERO) <= 0) {
                continue;
            }
            loans.add(new LoanService.LoanDeductionResult(due.loanId(), due.employeeId(), amount));
            remaining = remaining.subtract(amount);
        }

        List<DamageService.DamageDeductionResult> damages = new ArrayList<>();
        List<DamageService.DamageDeductionResult> oldestFirst = approvedDamages.stream()
                .sorted(Comparator.comparing(DamageService.DamageDeductionResult::damageId))
                .toList();
        for (DamageService.DamageDeductionResult damage : oldestFirst) {
            if (damage.amount().compareTo(remaining) > 0) {
                continue;
            }
            damages.add(damage);
            remaining = remaining.subtract(damage.amount());
        }

        return new EmployeeLine(worked, off, salary, dailyRate, pay, paye, nssf, nita, loans, damages);
    }

    public Totals calculateTotals(Agent agent, List<EmployeeLine> lines, BigDecimal vatRate, BigDecimal advanceBalance) {
        int days = lines.stream().mapToInt(EmployeeLine::daysWorked).sum();
        BigDecimal daysPay = sum(lines, EmployeeLine::pay);
        BigDecimal paye = sum(lines, EmployeeLine::paye);
        BigDecimal nssf = sum(lines, EmployeeLine::nssf);
        BigDecimal nita = sum(lines, EmployeeLine::nita);
        BigDecimal loans = sum(lines, EmployeeLine::loanTotal);
        BigDecimal damages = sum(lines, EmployeeLine::damageTotal);

        BigDecimal agentFee = calculateAgentFee(agent, lines.size(), daysPay);

        BigDecimal subtotal = daysPay.add(paye).add(nssf).add(nita).add(agentFee);
        BigDecimal vat = subtotal.multiply(vatRate).divide(HUNDRED, 2, RoundingMode.HALF_UP);

        BigDecimal beforeAdvance = subtotal.add(vat).subtract(loans).subtract(damages).max(BigDecimal.ZERO);
        BigDecimal advance = advanceBalance.min(beforeAdvance);
        BigDecimal payable = beforeAdvance.subtract(advance).setScale(2, RoundingMode.HALF_UP);

        return new Totals(days, daysPay, paye, nssf, nita, agentFee, vatRate, vat, loans, damages, advance, payable);
    }

    // Charge amount / percentage are nullable columns (only one of them is used per charge type), so
    // a missing value is treated as zero.
    private BigDecimal calculateAgentFee(Agent agent, int employeeCount, BigDecimal daysPay) {
        ChargeType type = agent.getChargeType();
        BigDecimal chargeAmount = agent.getChargeAmount() != null ? agent.getChargeAmount() : BigDecimal.ZERO;
        BigDecimal chargePercentage = agent.getChargePercentage() != null ? agent.getChargePercentage() : BigDecimal.ZERO;

        return switch (type) {
            case PER_EMPLOYEE -> chargeAmount
                    .multiply(BigDecimal.valueOf(employeeCount))
                    .setScale(2, RoundingMode.HALF_UP);

            case PERCENTAGE_OF_GROSS -> daysPay
                    .multiply(chargePercentage)
                    .divide(HUNDRED, 2, RoundingMode.HALF_UP);

            case FIXED_MONTHLY, CUSTOM -> chargeAmount.setScale(2, RoundingMode.HALF_UP);
        };
    }

    private BigDecimal sum(List<EmployeeLine> lines, java.util.function.Function<EmployeeLine, BigDecimal> extractor) {
        return lines.stream().map(extractor).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
