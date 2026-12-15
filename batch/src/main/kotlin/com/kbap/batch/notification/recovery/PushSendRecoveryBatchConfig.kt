package com.kbap.batch.notification.recovery

import com.kbap.batch.notification.nowInJvmZone
import com.kbap.batch.util.JobNameMdcListener
import com.kbap.common.domain.notification.PushDispatchService
import com.kbap.common.port.push.PushHandler
import org.slf4j.LoggerFactory
import org.springframework.batch.core.job.Job
import org.springframework.batch.core.job.builder.JobBuilder
import org.springframework.batch.core.job.parameters.RunIdIncrementer
import org.springframework.batch.core.repository.JobRepository
import org.springframework.batch.core.step.builder.StepBuilder
import org.springframework.batch.infrastructure.repeat.RepeatStatus
import org.springframework.batch.infrastructure.support.transaction.ResourcelessTransactionManager
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Clock
import java.time.Duration

@Configuration
class PushSendRecoveryBatchConfig(
    @Value("\${kbap.batch.push-send-recovery.min-age:2m}") private val minAge: Duration,
    @Value("\${kbap.batch.push-send-recovery.expire-after:2h}") private val expireAfter: Duration,
    @Value("\${kbap.batch.push-send-recovery.lookback:24h}") private val lookback: Duration,
    @Value("\${kbap.batch.push-send-recovery.page-size:100}") private val pageSize: Int,
    private val jobRepository: JobRepository,
    private val dispatchService: PushDispatchService,
    private val handler: PushHandler,
    private val jobNameMdcListener: JobNameMdcListener,
) {
    @Bean
    fun pushSendRecoveryJob(clock: Clock): Job {
        val step = StepBuilder("${JOB_NAME}Step", jobRepository)
            .tasklet({ contribution, _ ->
                val now = clock.nowInJvmZone()
                var cursor = 0L
                var sent = 0
                var failed = 0
                var expired = 0
                while (true) {
                    val page = dispatchService.prepareRecovery(now, minAge, expireAfter, lookback, cursor, pageSize)
                    cursor = page.lastNotificationId ?: break
                    expired += page.expired
                    val result = handler.deliver(page.prepared)
                    sent += result.sent
                    failed += result.failed
                }
                contribution.incrementWriteCount(sent.toLong())
                logger.info("푸시 발송 복구 sent={} failed={} expired={}", sent, failed, expired)
                RepeatStatus.FINISHED
            }, ResourcelessTransactionManager())
            .build()
        return JobBuilder(JOB_NAME, jobRepository)
            .incrementer(RunIdIncrementer())
            .listener(jobNameMdcListener)
            .start(step)
            .build()
    }

    companion object {
        const val JOB_NAME = "pushSendRecoveryJob"
        const val EVERY_5_MINUTES = "0 */5 * * * *"

        private val logger = LoggerFactory.getLogger(PushSendRecoveryBatchConfig::class.java)
    }
}
