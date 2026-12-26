package com.cloudbase.service.deploy;

/** A deploy that stops for a reason its owner can act on. The message is written for them. */
class DeployRefusedException extends RuntimeException {

    DeployRefusedException(String message) {
        super(message);
    }
}
