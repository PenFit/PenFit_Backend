package com.penfit.penfit.domain.rehearsal.repository;

import com.penfit.penfit.domain.rehearsal.entity.Rehearsal;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;

public interface RehearsalRepository extends JpaRepository<Rehearsal, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Rehearsal r where r.id = :id")
    Optional<Rehearsal> findByIdForUpdate(Long id);
}
