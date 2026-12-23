package skc.client.project.SKC_Backend_Files.Repo;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;
import skc.client.project.SKC_Backend_Files.entity.StaffActivityLog;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface StaffActivityLogRepo extends JpaRepository<StaffActivityLog, Long> {

    List<StaffActivityLog> findAllByOrderByLoginAtDesc();

    List<StaffActivityLog> findByLoginAtAfterOrderByLoginAtDesc(Instant after);

    List<StaffActivityLog> findByStaffIdOrderByLoginAtDesc(Long staffId);

    List<StaffActivityLog> findByStaffIdAndLoginAtAfterOrderByLoginAtDesc(Long staffId, Instant after);

    List<StaffActivityLog> findByStatus(String status);

    List<StaffActivityLog> findByStaffIdAndStatus(Long staffId, String status);

    Optional<StaffActivityLog> findBySessionKey(String sessionKey);

    Optional<StaffActivityLog> findFirstByStaffIdAndStatusOrderByLoginAtDesc(Long staffId, String status);

    @Transactional
    long deleteByLoginAtBetween(Instant start, Instant end);

    @Transactional
    long deleteByStaffIdAndLoginAtBetween(Long staffId, Instant start, Instant end);
}
