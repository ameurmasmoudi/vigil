package vigil.worker;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.data.redis.autoconfigure.DataRedisConnectionDetails;
import org.springframework.boot.data.redis.autoconfigure.DataRedisProperties;
import org.springframework.data.redis.connection.RedisPassword;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * The check queue, read with a long blocking pop.
 *
 * An idle worker waits on the empty queue. With a short wait it sends a command every second (about 86,000 a day),
 * so it waits {@code vigil.pop-wait-ms} instead (20 s: 3 commands a minute). Spring Data Redis cancels any command
 * that runs longer than {@code spring.data.redis.timeout} (2 s), the blocking pop included, so the pop gets its own
 * connection with a longer timeout; every other command keeps the short one. The factory is not a bean on purpose:
 * a second RedisConnectionFactory or StringRedisTemplate bean would replace Spring Boot's.
 */
@Component
public class CheckQueue implements DisposableBean {
  static final String KEY = "vigil:checks";

  private final LettuceConnectionFactory connectionFactory;
  private final StringRedisTemplate redis;
  private final long popWaitMs;

  public CheckQueue(DataRedisConnectionDetails details,
      DataRedisProperties properties,
      @Value("${vigil.pop-wait-ms}") long popWaitMs) {
    DataRedisConnectionDetails.Standalone standalone = details.getStandalone();
    if (standalone == null) {
      throw new IllegalStateException("the check queue supports a standalone Redis only");
    }
    RedisStandaloneConfiguration server = new RedisStandaloneConfiguration(standalone.getHost(), standalone.getPort());
    server.setDatabase(standalone.getDatabase());
    server.setUsername(details.getUsername());
    server.setPassword(RedisPassword.of(details.getPassword()));

    LettuceClientConfiguration.LettuceClientConfigurationBuilder client = LettuceClientConfiguration.builder()
        .commandTimeout(Duration.ofMillis(popWaitMs).plus(properties.getTimeout()));
    if (properties.getSsl().isEnabled() || details.getSslBundle() != null) {
      client.useSsl();
    }

    this.popWaitMs = popWaitMs;
    this.connectionFactory = new LettuceConnectionFactory(server, client.build());
    this.connectionFactory.afterPropertiesSet();
    this.connectionFactory.start();
    this.redis = new StringRedisTemplate(connectionFactory);
  }

  /** The next job, or null when none arrived within the wait. */
  public String pop() {
    return redis.opsForList().rightPop(KEY, popWaitMs, TimeUnit.MILLISECONDS);
  }

  @Override
  public void destroy() {
    connectionFactory.destroy();
  }
}
