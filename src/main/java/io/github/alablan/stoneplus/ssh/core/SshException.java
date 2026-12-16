package io.github.alablan.stoneplus.ssh.core;

import java.io.Serial;

/**
 * SSH 框架统一异常.
 *
 * @author Yanglf
 */
public class SshException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public SshException(String message) {
        super(message);
    }

    public SshException(String message, Throwable cause) {
        super(message, cause);
    }
}
