package dslabs.paxos;

import dslabs.framework.Address;
import dslabs.framework.Command;
import dslabs.framework.Message;
import java.io.Serializable;
import java.util.Map;
import lombok.Data;

@Data
final class BallotNumber implements Comparable<BallotNumber>, Serializable {
  private final int round;
  private final Address leaderId;

  @Override
  public int compareTo(BallotNumber other) {
    if (this.round != other.round) {
      return Integer.compare(this.round, other.round);
    }
    return this.leaderId.compareTo(other.leaderId);
  }
}

@Data
final class PValue implements Serializable {
  private final BallotNumber ballot;
  private final int slot;
  private final Command command;
}

@Data
final class P1aMessage implements Message {
  private final BallotNumber ballot;
}

@Data
final class P1bMessage implements Message {
  private final BallotNumber ballot;
  private final Map<Integer, PValue> accepted;
  private final Map<Integer, Command> decisions;
  private final int slotOut;
}

@Data
final class P2aMessage implements Message {
  private final PValue pvalue;
}

@Data
final class P2bMessage implements Message {
  private final BallotNumber ballot;
  private final int slot;
}

@Data
final class DecisionMessage implements Message {
  private final int slot;
  private final Command command;
}

@Data
final class HeartbeatMessage implements Message {
  private final BallotNumber ballot;
  private final int minSlotToClear;
}

@Data
final class HeartbeatReplyMessage implements Message {
  private final int slotOut;
  private final BallotNumber acceptorBallot;
}
