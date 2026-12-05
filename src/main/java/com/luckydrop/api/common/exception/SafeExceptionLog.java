package com.luckydrop.api.common.exception;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.StringJoiner;

public final class SafeExceptionLog {
    private SafeExceptionLog() { }

    public static String describe(Throwable failure) {
        StringJoiner result = new StringJoiner(" -> ");
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable cause = failure; cause != null && visited.add(cause) && visited.size() <= 8; cause = cause.getCause()) {
            String type = cause.getClass().getName();
            String location = "unavailable";
            for (StackTraceElement frame : cause.getStackTrace()) {
                if (frame.getClassName().startsWith("com.luckydrop.api.")
                        && frame.getClassName().matches("[A-Za-z0-9_.$]+")
                        && frame.getMethodName().matches("[A-Za-z0-9_$<>]+")) {
                    location = frame.getClassName() + "." + frame.getMethodName() + ":" + frame.getLineNumber();
                    break;
                }
            }
            result.add(type + "@" + location);
        }
        return result.toString();
    }
}
