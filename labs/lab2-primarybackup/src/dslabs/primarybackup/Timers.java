package dslabs.primarybackup;

import dslabs.atmostonce.AMOCommand;
import dslabs.framework.Timer;
import lombok.Data;

@Data
final class PingCheckTimer implements Timer {
  static final int PING_CHECK_MILLIS = 100;
}

@Data
final class PingTimer implements Timer {
  static final int PING_MILLIS = 25;
}

@Data
final class ClientTimer implements Timer {
  static final int CLIENT_RETRY_MILLIS = 100;

  // Your code here...
  private final int sequenceNum;
}

@Data
final class ForwardRetryTimer implements Timer {
  static final int FORWARD_RETRY_MILLIS = 25;
  private final AMOCommand command;
}

@Data
final class StateTransferTimer implements Timer {
  static final int STATE_TRANSFER_MILLIS = 25;
  private final int viewNum;
}
