package dslabs.paxos;

import dslabs.framework.Timer;
import lombok.Data;

@Data
final class ClientTimer implements Timer {
  static final int CLIENT_RETRY_MILLIS = 100;

  // Your code here...
  private final int sequenceNum;
}

// Your code here...
@Data
final class HeartbeatCheckTimer implements Timer {
  static final int HEARTBEAT_CHECK_MILLIS = 100;
}

@Data
final class HeartbeatTimer implements Timer {
  static final int HEARTBEAT_MILLIS = 25;
  private final BallotNumber ballotNumber;
}

@Data
final class ScoutTimer implements Timer {
  static final int SCOUT_RETRY_MILLIS = 50;
  private final BallotNumber ballotNumber;
}

@Data
final class CommanderTimer implements Timer {
  static final int COMMANDER_RETRY_MILLIS = 50;
  private final int slot;
}
