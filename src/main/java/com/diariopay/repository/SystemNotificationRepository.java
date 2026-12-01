package com.diariopay.repository;

import com.diariopay.model.SystemNotification;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface SystemNotificationRepository extends MongoRepository<SystemNotification, String> {
    List<SystemNotification> findAllByOrderByFechaDesc();
}