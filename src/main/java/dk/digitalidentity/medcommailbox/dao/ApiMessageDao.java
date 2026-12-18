package dk.digitalidentity.medcommailbox.dao;

import dk.digitalidentity.medcommailbox.model.entity.ApiMessage;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface ApiMessageDao extends JpaRepository<ApiMessage, Long> {
	// LAST_INSERT_ID(id) giver også rækkens id, når den fandtes i forvejen
	@Modifying
	@Query(value = "insert into api_message (group_id, file_name, file_size, created_at) values (:groupId, '', 0, :createdAt) " +
			"on duplicate key update id = last_insert_id(id)", nativeQuery = true)
	void insertIfMissing(@Param("groupId") String groupId, @Param("createdAt") LocalDateTime createdAt);

	@Query(value = "select last_insert_id()", nativeQuery = true)
	long lastInsertId();

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select a from ApiMessage a where a.id = :id")
	ApiMessage findByIdForUpdate(@Param("id") long id);

    List<ApiMessage> findByCreatedAtBefore(LocalDateTime before);
}
