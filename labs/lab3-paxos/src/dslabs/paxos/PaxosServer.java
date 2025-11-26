package dslabs.paxos;

import dslabs.atmostonce.AMOApplication;
import dslabs.atmostonce.AMOCommand;
import dslabs.framework.Address;
import dslabs.framework.Application;
import dslabs.framework.Command;
import dslabs.framework.Node;
import dslabs.framework.Result;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import lombok.EqualsAndHashCode;
import lombok.ToString;

@ToString(callSuper = true)
@EqualsAndHashCode(callSuper = true)
public class PaxosServer extends Node {
  /** All servers in the Paxos group, including this one. */
  private final Address[] servers;

  // Replica state
  private final AMOApplication<Application> app;
  private int slotIn;
  private int slotOut;
  private final Map<Integer, Command> proposals;
  private final Map<Integer, Command> decisions;

  // Acceptor state
  private BallotNumber acceptorBallot;
  private final Map<Integer, PValue> accepted;

  // Leader state
  private boolean leaderActive;
  private BallotNumber leaderBallot;

  private boolean scoutActive;
  private final Set<Address> scoutResponses;
  private final Map<Integer, PValue> scoutAccepted;

  private final Map<Integer, Set<Address>> commanderResponses;
  private int heartbeatsMissed;

  private int minSlotCleared;
  private final Map<Address, Integer> followerSlotOuts;
  private final Map<String, Address> clientAddresses;

  /* -----------------------------------------------------------------------------------------------
   *  Construction and Initialization
   * ---------------------------------------------------------------------------------------------*/
  public PaxosServer(Address address, Address[] servers, Application app) {
    super(address);
    this.servers = servers;

    this.app = new AMOApplication<>(app);
    this.slotIn = 1;
    this.slotOut = 1;
    this.proposals = new HashMap<>();
    this.decisions = new HashMap<>();
    this.acceptorBallot = new BallotNumber(0, address);
    this.accepted = new HashMap<>();
    this.leaderActive = false;
    this.leaderBallot = new BallotNumber(0, address);
    this.scoutActive = false;
    this.scoutResponses = new HashSet<>();
    this.scoutAccepted = new HashMap<>();
    this.commanderResponses = new HashMap<>();
    this.heartbeatsMissed = 0;
    this.minSlotCleared = 0;
    this.followerSlotOuts = new HashMap<>();
    this.clientAddresses = new HashMap<>();
  }

  @Override
  public void init() {
    set(new HeartbeatCheckTimer(), HeartbeatCheckTimer.HEARTBEAT_CHECK_MILLIS);
    startScout();
  }

  /* -----------------------------------------------------------------------------------------------
   *  Interface Methods
   * ---------------------------------------------------------------------------------------------*/

  /**
   * Return the status of a given slot in the server's local log.
   */
  public PaxosLogSlotStatus status(int logSlotNum) {
    if (logSlotNum <= minSlotCleared) {
      return PaxosLogSlotStatus.CLEARED;
    }
    if (decisions.containsKey(logSlotNum)) {
      return PaxosLogSlotStatus.CHOSEN;
    }
    if (accepted.containsKey(logSlotNum)) {
      return PaxosLogSlotStatus.ACCEPTED;
    }
    return PaxosLogSlotStatus.EMPTY;
  }

  /**
   * Return the command associated with a given slot in the server's local log.
   */
  public Command command(int logSlotNum) {
    if (logSlotNum <= minSlotCleared) {
      return null;
    }
    if (decisions.containsKey(logSlotNum)) {
      Command cmd = decisions.get(logSlotNum);
      if (cmd instanceof AMOCommand) {
        return ((AMOCommand) cmd).command();
      }
      return cmd;
    }
    if (accepted.containsKey(logSlotNum)) {
      Command cmd = accepted.get(logSlotNum).command();
      if (cmd instanceof AMOCommand) {
        return ((AMOCommand) cmd).command();
      }
      return cmd;
    }
    return null;
  }

  /**
   * Return the index of the first non-cleared slot in the server's local log.
   */
  public int firstNonCleared() {
    return minSlotCleared + 1;
  }

  /**
   * Return the index of the last non-empty slot in the server's local log.
   */
  public int lastNonEmpty() {
    int last = minSlotCleared;
    for (int slot : decisions.keySet()) {
      if (slot > last) {
        last = slot;
      }
    }
    for (int slot : accepted.keySet()) {
      if (slot > last) {
        last = slot;
      }
    }
    return last;
  }

  /* -----------------------------------------------------------------------------------------------
   *  Message Handlers
   * ---------------------------------------------------------------------------------------------*/
  private void handlePaxosRequest(PaxosRequest m, Address sender) {
    Command cmd = m.command();

    if (cmd instanceof AMOCommand) {
      AMOCommand amoCmd = (AMOCommand) cmd;
      clientAddresses.put(amoCmd.clientId(), sender);
      if (app.alreadyExecuted(amoCmd)) {
        Result result = app.execute(amoCmd);
        send(new PaxosReply(result), sender);
        return;
      }
    }
    propose(cmd);
  }

  private void handleP1aMessage(P1aMessage m, Address sender) {
    BallotNumber b = m.ballot();
    if (b.compareTo(acceptorBallot) > 0) {
      acceptorBallot = b;
    }
    P1bMessage reply = new P1bMessage(acceptorBallot, new HashMap<>(accepted),
                                       new HashMap<>(decisions), slotOut);
    send(reply, sender);
  }

  private void handleP1bMessage(P1bMessage m, Address sender) {
    if (!scoutActive) {
      return;
    }
    if (m.ballot().compareTo(leaderBallot) > 0) {
      if (m.ballot().compareTo(acceptorBallot) > 0) {
        acceptorBallot = m.ballot();
      }
      scoutActive = false;
      leaderActive = false;
      heartbeatsMissed = 1;
      return;
    }

    if (!m.ballot().equals(leaderBallot)) {
      return;
    }

    scoutResponses.add(sender);
    for (Map.Entry<Integer, PValue> entry : m.accepted().entrySet()) {
      int slot = entry.getKey();
      PValue pv = entry.getValue();
      PValue existing = scoutAccepted.get(slot);
      if (existing == null || pv.ballot().compareTo(existing.ballot()) > 0) {
        scoutAccepted.put(slot, pv);
      }
    }
    for (Map.Entry<Integer, Command> entry : m.decisions().entrySet()) {
      int slot = entry.getKey();
      if (!decisions.containsKey(slot)) {
        decisions.put(slot, entry.getValue());
      }
    }

    if (scoutResponses.size() > servers.length / 2) {
      scoutActive = false;
      leaderActive = true;

      for (Map.Entry<Integer, PValue> entry : scoutAccepted.entrySet()) {
        int slot = entry.getKey();
        PValue pv = entry.getValue();
        if (!decisions.containsKey(slot)) {
          proposals.put(slot, pv.command());
        }
      }

      executeDecisions();
      for (Map.Entry<Integer, Command> entry : proposals.entrySet()) {
        int slot = entry.getKey();
        if (!decisions.containsKey(slot)) {
          startCommander(slot, entry.getValue());
        }
      }

      set(new HeartbeatTimer(leaderBallot), HeartbeatTimer.HEARTBEAT_MILLIS);
    }
  }

  private void handleP2aMessage(P2aMessage m, Address sender) {
    PValue pv = m.pvalue();
    BallotNumber b = pv.ballot();
    int slot = pv.slot();

    if (b.compareTo(acceptorBallot) >= 0) {
      acceptorBallot = b;
      if (!decisions.containsKey(slot)) {
        PValue existing = accepted.get(slot);
        if (existing == null || b.compareTo(existing.ballot()) >= 0) {
          accepted.put(slot, pv);
        }
      }
      send(new P2bMessage(b, slot), sender);
    }
  }

  private void handleP2bMessage(P2bMessage m, Address sender) {
    int slot = m.slot();
    if (decisions.containsKey(slot)) {
      return;
    }
    if (!leaderActive) {
      return;
    }

    if (m.ballot().compareTo(leaderBallot) > 0) {
      if (m.ballot().compareTo(acceptorBallot) > 0) {
        acceptorBallot = m.ballot();
      }
      leaderActive = false;
      heartbeatsMissed = 1;
      return;
    }

    if (!m.ballot().equals(leaderBallot)) {
      return;
    }

    Set<Address> responses = commanderResponses.computeIfAbsent(slot, k -> new HashSet<>());
    responses.add(sender);

    if (responses.size() > servers.length / 2) {
      Command cmd = proposals.get(slot);
      if (cmd != null) {
        decide(slot, cmd);
      }
    }
  }

  private void handleDecisionMessage(DecisionMessage m, Address sender) {
    int slot = m.slot();
    Command cmd = m.command();

    if (!decisions.containsKey(slot)) {
      decisions.put(slot, cmd);
      executeDecisions();
    }
  }

  private void handleHeartbeatMessage(HeartbeatMessage m, Address sender) {
    BallotNumber b = m.ballot();
    if (b.compareTo(acceptorBallot) > 0) {
      acceptorBallot = b;
    }

    if (b.compareTo(leaderBallot) >= 0) {
      if (leaderActive && !b.leaderId().equals(address())) {
        leaderActive = false;
      }
      if (scoutActive && b.compareTo(leaderBallot) > 0) {
        scoutActive = false;
      }
      heartbeatsMissed = 0;
    }

    int minSlot = m.minSlotToClear();
    if (minSlot > minSlotCleared) {
      garbageCollect(minSlot);
    }

    send(new HeartbeatReplyMessage(slotOut, acceptorBallot), sender);
  }

  private void handleHeartbeatReplyMessage(HeartbeatReplyMessage m, Address sender) {
    if (leaderActive) {
      if (m.acceptorBallot().compareTo(leaderBallot) > 0) {
        if (m.acceptorBallot().compareTo(acceptorBallot) > 0) {
          acceptorBallot = m.acceptorBallot();
        }
        leaderActive = false;
        heartbeatsMissed = 1;
        return;
      }

      followerSlotOuts.put(sender, m.slotOut());
      for (int slot = m.slotOut(); slot < slotOut; slot++) {
        if (decisions.containsKey(slot)) {
          send(new DecisionMessage(slot, decisions.get(slot)), sender);
        }
      }
    }
  }

  /* -----------------------------------------------------------------------------------------------
   *  Timer Handlers
   * ---------------------------------------------------------------------------------------------*/
  private void onHeartbeatCheckTimer(HeartbeatCheckTimer t) {
    if (!leaderActive && !scoutActive) {
      heartbeatsMissed++;
      if (heartbeatsMissed >= 2) {
        startScout();
      }
    }
    set(t, HeartbeatCheckTimer.HEARTBEAT_CHECK_MILLIS);
  }

  private void onHeartbeatTimer(HeartbeatTimer t) {
    if (leaderActive && t.ballotNumber().equals(leaderBallot)) {
      int minSlotToClear = 0;
      if (followerSlotOuts.size() >= servers.length - 1) {
        int minSlot = slotOut;
        for (int serverSlotOut : followerSlotOuts.values()) {
          minSlot = Math.min(minSlot, serverSlotOut);
        }
        minSlotToClear = minSlot - 1;
      }

      if (minSlotToClear > minSlotCleared) {
        garbageCollect(minSlotToClear);
      }

      HeartbeatMessage heartbeat = new HeartbeatMessage(leaderBallot, minSlotToClear);
      for (Address server : servers) {
        if (!server.equals(address())) {
          send(heartbeat, server);
        }
      }

      set(t, HeartbeatTimer.HEARTBEAT_MILLIS);
    }
  }

  private void onScoutTimer(ScoutTimer t) {
    if (scoutActive && t.ballotNumber().equals(leaderBallot)) {
      P1aMessage p1a = new P1aMessage(leaderBallot);
      for (Address server : servers) {
        if (!server.equals(address())) {
          send(p1a, server);
        }
      }
      set(t, ScoutTimer.SCOUT_RETRY_MILLIS);
    }
  }

  private void onCommanderTimer(CommanderTimer t) {
    int slot = t.slot();

    if (leaderActive && !decisions.containsKey(slot) && proposals.containsKey(slot)) {
      Command cmd = proposals.get(slot);
      PValue pv = new PValue(leaderBallot, slot, cmd);
      P2aMessage p2a = new P2aMessage(pv);
      for (Address server : servers) {
        if (!server.equals(address())) {
          send(p2a, server);
        }
      }
      set(t, CommanderTimer.COMMANDER_RETRY_MILLIS);
    }
  }

  /* -----------------------------------------------------------------------------------------------
   *  Utils
   * ---------------------------------------------------------------------------------------------*/
  private void startScout() {
    int newRound = Math.max(leaderBallot.round(), acceptorBallot.round()) + 1;
    leaderBallot = new BallotNumber(newRound, address());

    scoutActive = true;
    scoutResponses.clear();
    scoutAccepted.clear();
    heartbeatsMissed = 0;

    if (leaderBallot.compareTo(acceptorBallot) > 0) {
      acceptorBallot = leaderBallot;
    }
    scoutResponses.add(address());
    for (Map.Entry<Integer, PValue> entry : accepted.entrySet()) {
      scoutAccepted.put(entry.getKey(), entry.getValue());
    }

    if (scoutResponses.size() > servers.length / 2) {
      scoutActive = false;
      leaderActive = true;
      executeDecisions();
      set(new HeartbeatTimer(leaderBallot), HeartbeatTimer.HEARTBEAT_MILLIS);
      return;
    }

    P1aMessage p1a = new P1aMessage(leaderBallot);
    for (Address server : servers) {
      if (!server.equals(address())) {
        send(p1a, server);
      }
    }
    set(new ScoutTimer(leaderBallot), ScoutTimer.SCOUT_RETRY_MILLIS);
  }

  private void startCommander(int slot, Command cmd) {
    PValue pv = new PValue(leaderBallot, slot, cmd);

    boolean selfAccepted = false;
    if (leaderBallot.compareTo(acceptorBallot) >= 0 && !decisions.containsKey(slot)) {
      acceptorBallot = leaderBallot;
      PValue existing = accepted.get(slot);
      if (existing == null || leaderBallot.compareTo(existing.ballot()) >= 0) {
        accepted.put(slot, pv);
      }
      selfAccepted = true;
    }

    Set<Address> responses = commanderResponses.computeIfAbsent(slot, k -> new HashSet<>());
    responses.clear();
    if (selfAccepted) {
      responses.add(address());
    }

    if (responses.size() > servers.length / 2) {
      decide(slot, cmd);
      return;
    }

    P2aMessage p2a = new P2aMessage(pv);
    for (Address server : servers) {
      if (!server.equals(address())) {
        send(p2a, server);
      }
    }
    set(new CommanderTimer(slot), CommanderTimer.COMMANDER_RETRY_MILLIS);
  }

  private void propose(Command cmd) {
    for (Map.Entry<Integer, Command> entry : decisions.entrySet()) {
      if (entry.getValue().equals(cmd)) {
        return;
      }
    }
    for (Map.Entry<Integer, Command> entry : proposals.entrySet()) {
      if (entry.getValue().equals(cmd)) {
        return;
      }
    }

    while (decisions.containsKey(slotIn) || proposals.containsKey(slotIn)) {
      slotIn++;
    }

    int slot = slotIn++;
    proposals.put(slot, cmd);

    if (leaderActive) {
      startCommander(slot, cmd);
    }
  }

  private void decide(int slot, Command cmd) {
    decisions.put(slot, cmd);
    commanderResponses.remove(slot);

    DecisionMessage decision = new DecisionMessage(slot, cmd);
    for (Address server : servers) {
      if (!server.equals(address())) {
        send(decision, server);
      }
    }

    executeDecisions();
  }

  private void executeDecisions() {
    while (decisions.containsKey(slotOut)) {
      Command cmd = decisions.get(slotOut);

      Result result = app.execute(cmd);

      if (cmd instanceof AMOCommand) {
        AMOCommand amoCmd = (AMOCommand) cmd;
        Address client = clientAddresses.get(amoCmd.clientId());
        if (client != null) {
          send(new PaxosReply(result), client);
        }
      }

      Command proposed = proposals.get(slotOut);
      if (proposed != null && !proposed.equals(cmd)) {
        propose(proposed);
      }
      proposals.remove(slotOut);

      slotOut++;
    }
  }

  private void garbageCollect(int upToSlot) {
    if (upToSlot <= minSlotCleared) {
      return;
    }

    for (int slot = minSlotCleared + 1; slot <= upToSlot; slot++) {
      decisions.remove(slot);
      accepted.remove(slot);
      proposals.remove(slot);
      commanderResponses.remove(slot);
    }
    minSlotCleared = upToSlot;
  }
}
