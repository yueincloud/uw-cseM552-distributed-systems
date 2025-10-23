package dslabs.primarybackup;

import com.google.common.base.Objects;
import dslabs.atmostonce.AMOCommand;
import dslabs.atmostonce.AMOResult;
import dslabs.framework.Address;
import dslabs.framework.Client;
import dslabs.framework.Command;
import dslabs.framework.Node;
import dslabs.framework.Result;
import dslabs.kvstore.KVStore.Append;
import dslabs.kvstore.KVStore.Get;
import dslabs.kvstore.KVStore.Put;
import lombok.EqualsAndHashCode;
import lombok.ToString;

@ToString(callSuper = true)
@EqualsAndHashCode(callSuper = true)
class PBClient extends Node implements Client {
  private final Address viewServer;

  // Your code here...
  private int sequenceNum = 0;
  private View cachedView;
  private AMOCommand pendingCommand;
  private AMOResult lastResult;

  /* -----------------------------------------------------------------------------------------------
   *  Construction and Initialization
   * ---------------------------------------------------------------------------------------------*/
  public PBClient(Address address, Address viewServer) {
    super(address);
    this.viewServer = viewServer;
  }

  @Override
  public synchronized void init() {
    // Your code here...
    send(new GetView(), this.viewServer);
  }

  /* -----------------------------------------------------------------------------------------------
   *  Client Methods
   * ---------------------------------------------------------------------------------------------*/
  @Override
  public synchronized void sendCommand(Command command) {
    // Your code here...
    if (!(command instanceof Get) && !(command instanceof Put) && !(command instanceof Append)) {
      throw new IllegalArgumentException();
    }
    this.sequenceNum = this.sequenceNum + 1;
    this.pendingCommand = new AMOCommand(command, this.sequenceNum, address().toString());
    this.lastResult = null;

    if (this.cachedView != null && this.cachedView.primary() != null) {
      send(new Request(this.pendingCommand, this.cachedView.viewNum()), this.cachedView.primary());
    }

    // Always set timer to retry
    set(new ClientTimer(this.sequenceNum), ClientTimer.CLIENT_RETRY_MILLIS);
  }

  @Override
  public synchronized boolean hasResult() {
    // Your code here...
    if (this.lastResult != null) {
      return true;
    }
    return false;
  }

  @Override
  public synchronized Result getResult() throws InterruptedException {
    // Your code here...
    while (lastResult == null) {
      wait();
    }
    return lastResult.result();
  }

  /* -----------------------------------------------------------------------------------------------
   *  Message Handlers
   * ---------------------------------------------------------------------------------------------*/
  private synchronized void handleReply(Reply m, Address sender) {
    // Your code here...
    if (Objects.equal(this.sequenceNum, m.result().sequenceNum()) && this.lastResult == null) {
      this.lastResult = m.result();
      notify();
    }
  }

  private synchronized void handleViewReply(ViewReply m, Address sender) {
    // Your code here...
    this.cachedView = m.view();
  }

  // Your code here...
  private synchronized void handleErrWrongServer(ErrWrongServer m, Address sender) {
    // Server is not primary, refresh view
    send(new GetView(), this.viewServer);
  }

  /* -----------------------------------------------------------------------------------------------
   *  Timer Handlers
   * ---------------------------------------------------------------------------------------------*/
  private synchronized void onClientTimer(ClientTimer t) {
    // Your code here...
    if (Objects.equal(this.sequenceNum, t.sequenceNum()) && this.lastResult == null) {
      send(new GetView(), this.viewServer);

      if (this.cachedView != null && this.cachedView.primary() != null) {
        send(
            new Request(this.pendingCommand, this.cachedView.viewNum()), this.cachedView.primary());
      }

      set(t, ClientTimer.CLIENT_RETRY_MILLIS);
    }
  }
}
