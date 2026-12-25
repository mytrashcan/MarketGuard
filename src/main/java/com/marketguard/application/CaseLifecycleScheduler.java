package com.marketguard.application;

import com.marketguard.config.SurveillanceProperties;
import com.marketguard.detection.casework.CaseStatus;
import com.marketguard.domain.casework.CaseStatusHistory;
import com.marketguard.domain.casework.CaseStatusHistoryRepository;
import com.marketguard.domain.casework.SurveillanceCase;
import com.marketguard.domain.casework.SurveillanceCaseRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Slf4j
@Component
public class CaseLifecycleScheduler {

    private static final EnumSet<CaseStatus> ACTIVE_STATUSES = EnumSet.of(
            CaseStatus.NEW, CaseStatus.REVIEWING, CaseStatus.WATCHING, CaseStatus.ESCALATED);

    private final SurveillanceCaseRepository caseRepository;
    private final CaseStatusHistoryRepository historyRepository;
    private final SurveillanceProperties properties;
    private final CaseObservability observability;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    public CaseLifecycleScheduler(SurveillanceCaseRepository caseRepository,
                                  CaseStatusHistoryRepository historyRepository,
                                  SurveillanceProperties properties,
                                  CaseObservability observability,
                                  PlatformTransactionManager transactionManager,
                                  Clock clock) {
        this.caseRepository = caseRepository;
        this.historyRepository = historyRepository;
        this.properties = properties;
        this.observability = observability;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${surveillance.lifecycle-interval:PT1M}")
    public void closeInactiveCases() {
        Instant now = clock.instant();
        Instant cutoff = now.minus(properties.inactivityTimeout());
        List<Long> candidateIds = caseRepository
                .findTop200ByStatusInAndLastDetectedAtBeforeOrderByLastDetectedAtAsc(ACTIVE_STATUSES, cutoff)
                .stream()
                .map(SurveillanceCase::getId)
                .toList();
        for (Long caseId : candidateIds) {
            try {
                closeOne(caseId, now, cutoff);
            } catch (ObjectOptimisticLockingFailureException conflict) {
                log.debug("사건 #{} 자동 종결 중 동시 수정이 발생해 이번 주기에서는 건너뜁니다.", caseId);
            }
        }
    }

    private void closeOne(Long caseId, Instant now, Instant cutoff) {
        Boolean closed = transactionTemplate.execute(status -> {
            SurveillanceCase value = caseRepository.findById(caseId).orElse(null);
            if (value == null || !ACTIVE_STATUSES.contains(value.getStatus())
                    || !value.getLastDetectedAt().isBefore(cutoff)) {
                return Boolean.FALSE;
            }
            CaseStatus previous = value.getStatus();
            value.closeForInactivity(now, "설정된 비활성 시간 동안 새 신호가 없어 자동 종결");
            historyRepository.save(new CaseStatusHistory(value.getId(), previous, CaseStatus.CLOSED,
                    "system", value.getClosureReason(), value.getClosureDetail(), now));
            return Boolean.TRUE;
        });
        if (Boolean.TRUE.equals(closed)) {
            observability.transitioned(CaseStatus.CLOSED);
        }
    }
}
