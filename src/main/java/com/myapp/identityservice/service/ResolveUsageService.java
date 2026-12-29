package com.myapp.identityservice.service;

import com.myapp.identityservice.exception.TooManyRequestsException;
import com.myapp.identityservice.repository.ResolveUsageRepository;
import com.myapp.identityservice.util.CuidGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;

/**
 * Per-user daily quota for resolve-or-create. A legitimate client resolves a handful
 * of hand-picked contacts at team/trip creation, so the default of 300/day is far
 * above real use while making bulk contact enumeration impractical.
 */
@Service
public class ResolveUsageService {

    private static final Logger logger = LoggerFactory.getLogger(ResolveUsageService.class);

    private final ResolveUsageRepository resolveUsageRepository;
    private final CuidGenerator cuidGenerator;
    private final int dailyLimit;

    public ResolveUsageService(ResolveUsageRepository resolveUsageRepository,
                               CuidGenerator cuidGenerator,
                               @Value("${identity.resolve.daily-limit:300}") int dailyLimit) {
        this.resolveUsageRepository = resolveUsageRepository;
        this.cuidGenerator = cuidGenerator;
        this.dailyLimit = dailyLimit;
    }

    /**
     * Count one resolve-or-create call for the user and reject with a generic 429
     * once the daily limit is exceeded. A non-positive limit disables the quota.
     */
    @Transactional
    public void recordAndEnforce(String userId) {
        if (dailyLimit <= 0 || userId == null) {
            return;
        }

        LocalDate today = LocalDate.now();
        resolveUsageRepository.upsertIncrement(cuidGenerator.generate(), userId, today);
        Integer count = resolveUsageRepository.findCount(userId, today);

        if (count != null && count > dailyLimit) {
            logger.warn("resolve-or-create daily limit exceeded: userId={}, count={}, limit={}",
                    userId, count, dailyLimit);
            throw new TooManyRequestsException();
        }
    }
}
