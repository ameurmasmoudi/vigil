package vigil.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.StringRedisTemplate;

// The worker waits on an empty queue for longer than the Redis command timeout (spring.data.redis.timeout).
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {"spring.data.redis.timeout=1000", "vigil.pop-wait-ms=3000"})
class BlockingPopTimeoutTest {

  @Autowired
  CheckQueue checkQueue;

  @Autowired
  StringRedisTemplate redis;

  @Test
  void popWaitsLongerThanTheCommandTimeoutAndReturnsEmpty() {
    long start = System.nanoTime();
    String json = checkQueue.pop();
    long elapsedMs = (System.nanoTime() - start) / 1_000_000;

    assertThat(json).isNull();
    assertThat(elapsedMs).isGreaterThanOrEqualTo(2900);
  }

  // The running CheckWorker reads the queue through CheckQueue. The job is stale, so it is dropped without a check.
  @Test
  void runningWorkerTakesAQueuedJob() throws InterruptedException {
    redis.opsForList().leftPush(CheckQueue.KEY,
        "{\"siteId\":1,\"url\":\"http://example.invalid\",\"scheduledAt\":\"2000-01-01T00:00:00Z\"}");
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (redis.opsForList().size(CheckQueue.KEY) > 0 && System.nanoTime() < deadline) {
      Thread.sleep(100);
    }
    assertThat(redis.opsForList().size(CheckQueue.KEY)).isZero();
  }

  // Why CheckQueue has its own connection: the shared one cancels a pop longer than the command timeout.
  @Test
  void sharedConnectionCancelsALongPop() {
    assertThatThrownBy(() -> redis.opsForList().rightPop("vigil:test-empty", 3000, TimeUnit.MILLISECONDS))
        .isInstanceOf(QueryTimeoutException.class);
  }
}
