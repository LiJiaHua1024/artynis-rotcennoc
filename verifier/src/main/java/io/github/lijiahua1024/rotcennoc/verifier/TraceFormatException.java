package io.github.lijiahua1024.rotcennoc.verifier;

/** The trace cannot be trusted: it is cut off, out of sequence or not in the expected format. */
public class TraceFormatException extends Exception {
    public TraceFormatException(String message) {
        super(message);
    }

    public TraceFormatException(String message, Throwable cause) {
        super(message, cause);
    }
}
