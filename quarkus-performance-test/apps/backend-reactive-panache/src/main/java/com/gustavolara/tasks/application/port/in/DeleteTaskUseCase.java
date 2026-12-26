package com.gustavolara.tasks.application.port.in;

import java.util.concurrent.CompletionStage;

public interface DeleteTaskUseCase {
	CompletionStage<Void> delete(Long id);
}
