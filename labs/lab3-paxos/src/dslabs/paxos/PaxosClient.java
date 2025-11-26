package dslabs.paxos;

import dslabs.atmostonce.AMOCommand;
import dslabs.atmostonce.AMOResult;
import dslabs.framework.Address;
import dslabs.framework.Client;
import dslabs.framework.Command;
import dslabs.framework.Node;
import dslabs.framework.Result;
import lombok.EqualsAndHashCode;
import lombok.ToString;

@ToString(callSuper = true)
@EqualsAndHashCode(callSuper = true)
public final class PaxosClient extends Node implements Client {
  private final Address[] servers;

  // Your code here...
  private int sequenceNum;
  private AMOCommand pendingCommand;
  private Result result;

  /* -----------------------------------------------------------------------------------------------
   *  Construction and Initialization
   * ---------------------------------------------------------------------------------------------*/
  public PaxosClient(Address address, Address[] servers) {
    super(address);
    this.servers = servers;
    this.sequenceNum = 0;
  }

  @Override
  public synchronized void init() {
    // No need to initialize
  }

  /* -----------------------------------------------------------------------------------------------
   *  Client Methods
   * ---------------------------------------------------------------------------------------------*/
  @Override
  public synchronized void sendCommand(Command operation) {
    // Your code here...
    this.sequenceNum++;
    this.pendingCommand = new AMOCommand(operation, this.sequenceNum, address().toString());
    this.result = null;

    PaxosRequest request = new PaxosRequest(this.pendingCommand);
    for (Address server : this.servers) {
      send(request, server);
    }
    set(new ClientTimer(this.sequenceNum), ClientTimer.CLIENT_RETRY_MILLIS);
  }

  @Override
  public synchronized boolean hasResult() {
    // Your code here...
    return this.result != null;
  }

  @Override
  public synchronized Result getResult() throws InterruptedException {
    // Your code here...
    while (result == null) {
      wait();
    }
    return result;
  }

  /* -----------------------------------------------------------------------------------------------
   * Message Handlers
   * ---------------------------------------------------------------------------------------------*/
  private synchronized void handlePaxosReply(PaxosReply m, Address sender) {
    if (this.pendingCommand == null) {
      return;
    }
    Result ret = m.result();
    if (ret instanceof AMOResult) {
      AMOResult amoRet = (AMOResult) ret;
      if (this.pendingCommand.sequenceNum() != amoRet.sequenceNum()) {
        return;
      }
      this.result = amoRet.result();
      this.pendingCommand = null;
      notify();
    } else {
      this.result = ret;
      this.pendingCommand = null;
      notify();
    }
  }

  /* -----------------------------------------------------------------------------------------------
   *  Timer Handlers
   * ---------------------------------------------------------------------------------------------*/
  private synchronized void onClientTimer(ClientTimer t) {
    // Your code here...
    if (this.pendingCommand != null) {
      PaxosRequest request = new PaxosRequest(this.pendingCommand);
      for (Address server : this.servers) {
        send(request, server);
      }

      // Set timer for next retry
      set(t, ClientTimer.CLIENT_RETRY_MILLIS);
    }
  }
}
