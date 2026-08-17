package com.pathayam.rider.repo;

import com.pathayam.rider.domain.OutboxMessage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface OutboxRepository extends JpaRepository<OutboxMessage, UUID> {

    /**
     * Locks up to {@code batchSize} unpublished rows, skipping any already
     * locked by a concurrent poller instance, so two pollers never publish
     * the same row (edge case B25).
     */
    @Query(value = "select * from outbox where published_at is null "
            + "order by created_at asc limit :batchSize for update skip locked",
           nativeQuery = true)
    List<OutboxMessage> lockNextUnpublishedBatch(@Param("batchSize") int batchSize);
}
