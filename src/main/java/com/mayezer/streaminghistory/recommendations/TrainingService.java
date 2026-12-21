package com.mayezer.streaminghistory.recommendations;

import java.time.Instant;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TrainingService {
    private final TrainingRepository repository;
    public TrainingService(TrainingRepository repository) { this.repository = repository; }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public TrainingDataset.Dataset snapshot() {
        return TrainingDataset.prepare(repository.inputs(), Instant.now());
    }
}
