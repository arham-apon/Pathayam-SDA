package com.pathayam.driver.repo;

import com.pathayam.driver.domain.OutboxMessage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface OutboxRepository extends JpaRepository<OutboxMessage, UUID> {

    @Query(value = "select * from outbox where published_at is null "
            + "order by created_at asc limit :batchSize for update skip locked",
           nativeQuery = true)
    List<OutboxMessage> lockNextUnpublishedBatch(@Param("batchSize") int batchSize);
}
