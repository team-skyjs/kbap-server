package com.kbap.batch.notification.redelivery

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
class UnsentPushRedeliveryBatchConfig(
    @Value("\${kbap.batch.push-redelivery.min-age:2m}") private val minAge: Duration,
    @Value("\${kbap.batch.push-redelivery.expire-after:2h}") private val expireAfter: Duration,
    @Value("\${kbap.batch.push-redelivery.lookback:24h}") private val lookback: Duration,
    @Value("\${kbap.batch.push-redelivery.page-size:100}") private val pageSize: Int,
    private val jobRepository: JobRepository,
    private val dispatchService: PushDispatchService,
    private val handler: PushHandler,
    private val jobNameMdcListener: JobNameMdcListener,
) {
    @Bean
    fun unsentPushRedeliveryJob(clock: Clock): Job {
        val step = StepBuilder("${JOB_NAME}Step", jobRepository)
            .tasklet({ contribution, _ ->
                val now = clock.nowInJvmZone()
                var cursor = 0L
                var sent = 0
                var failed = 0
                var expired = 0
                while (true) {
                    val page = dispatchService.prepareRedelivery(now, minAge, expireAfter, lookback, cursor, pageSize)
                    cursor = page.lastNotificationId ?: break
                    expired += page.expired
                    val result = handler.deliver(page.prepared)
                    sent += result.sent
                    failed += result.failed
                }
                contribution.incrementWriteCount(sent.toLong())
                logger.info("미발송 푸시 재발송 sent={} failed={} expired={}", sent, failed, expired)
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
        const val JOB_NAME = "unsentPushRedeliveryJob"
        const val EVERY_5_MINUTES = "0 */5 * * * *"

        private val logger = LoggerFactory.getLogger(UnsentPushRedeliveryBatchConfig::class.java)
    }
}
