package skc.client.project.SKC_Backend_Files.Repo;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;
import skc.client.project.SKC_Backend_Files.entity.ClientActivityLog;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface ClientActivityLogRepo extends JpaRepository<ClientActivityLog, Long> {

    List<ClientActivityLog> findAllByOrderByLoginAtDesc();

    List<ClientActivityLog> findByLoginAtAfterOrderByLoginAtDesc(Instant after);

    List<ClientActivityLog> findByClientIdOrderByLoginAtDesc(Long clientId);

    List<ClientActivityLog> findByClientIdAndLoginAtAfterOrderByLoginAtDesc(Long clientId, Instant after);

    List<ClientActivityLog> findByStatus(String status);

    List<ClientActivityLog> findByClientIdAndStatus(Long clientId, String status);

    Optional<ClientActivityLog> findBySessionKey(String sessionKey);

    Optional<ClientActivityLog> findFirstByClientIdAndStatusOrderByLoginAtDesc(Long clientId, String status);

    @Transactional
    long deleteByLoginAtBetween(Instant start, Instant end);

    @Transactional
    long deleteByClientIdAndLoginAtBetween(Long clientId, Instant start, Instant end);
}
