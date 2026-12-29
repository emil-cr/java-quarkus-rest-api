package org.company.api;

public class ApiException extends RuntimeException {
    private final int status;

    public ApiException(int status, String message) {
        super(message);
        this.status = status;
    }

    public int status() { return status; }
    static ApiException notFound(String resource) { return new ApiException(404, resource + " was not found."); }
    static ApiException conflict(String message) { return new ApiException(409, message); }
    static ApiException invalid(String message) { return new ApiException(400, message); }
}
