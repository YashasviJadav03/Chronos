package io.chronos.worker;

import java.util.Map;

@FunctionalInterface
public interface ActivityHandler {
    Map<String, Object> execute(TaskContext context) throws Exception;
}
