package dslabs.primarybackup;

import dslabs.atmostonce.AMOApplication;
import dslabs.atmostonce.AMOCommand;
import dslabs.atmostonce.AMOResult;
import dslabs.framework.Address;
import dslabs.framework.Application;
import dslabs.framework.Node;
import dslabs.kvstore.KVStore.Get;
import dslabs.kvstore.KVStore.GetResult;
import lombok.EqualsAndHashCode;
import lombok.ToString;

@ToString(callSuper = true)
@EqualsAndHashCode(callSuper = true)
class PBServer extends Node {
  private final Address viewServer;

  // Your code here...
  private View previousView = new View(ViewServer.STARTUP_VIEWNUM, null, null);
  private View currentView = new View(ViewServer.STARTUP_VIEWNUM, null, null);
  private boolean isPrimary = false;
  private boolean isBackup = false;
  private AMOCommand inflightOp = null;
  private Address inflightOpClient = null;
  private boolean stateTransferring = false;
  private int stateTransferReceivedForView = -1;
  private AMOApplication<Application> amoApp;

  /* -----------------------------------------------------------------------------------------------
   *  Construction and Initialization
   * ---------------------------------------------------------------------------------------------*/
  PBServer(Address address, Address viewServer, Application app) {
    super(address);
    this.viewServer = viewServer;

    // Your code here...
    this.amoApp = new AMOApplication<>(app);
  }

  @Override
  public void init() {
    // Your code here...
    send(new Ping(ViewServer.STARTUP_VIEWNUM), viewServer);
    set(new PingTimer(), PingTimer.PING_MILLIS);
  }

  /* -----------------------------------------------------------------------------------------------
   *  Message Handlers
   * ---------------------------------------------------------------------------------------------*/
  private void handleRequest(Request m, Address sender) {
    // Your code here...
    if (m.viewNum() != this.currentView.viewNum() || !this.isPrimary) {
      send(new ErrWrongServer(), sender);
      return;
    }
    if (this.stateTransferring || this.inflightOp != null) {
      return;
    }

    // Set the inflight operation
    inflightOp = m.command();
    inflightOpClient = sender;
    if (this.currentView.backup() != null) {
      System.out.println(
          String.format(
              "[%s]forward to backup[%s]: %d",
              address().toString(), currentView.backup().toString(), m.command().sequenceNum()));
      send(new Forward(m.command(), currentView.viewNum()), currentView.backup());
      System.out.println(
          String.format(
              "[%s]forwarded to backup[%s]: %d",
              address().toString(), currentView.backup().toString(), m.command().sequenceNum()));
      set(new ForwardRetryTimer(m.command()), ForwardRetryTimer.FORWARD_RETRY_MILLIS);
    } else {
      System.out.println(
          String.format(
              "[%s]executing directly: %d", address().toString(), m.command().sequenceNum()));
      AMOResult result = amoApp.execute(inflightOp);
      send(new Reply(result), inflightOpClient);
      inflightOp = null;
      inflightOpClient = null;
    }
  }

  private void handleViewReply(ViewReply m, Address sender) {
    // Your code here...
    View newView = m.view();
    if (newView.viewNum() > currentView.viewNum()) {
      System.out.println(
          String.format("[%s]begin view change: %d", address().toString(), newView.viewNum()));
      previousView = currentView;
      currentView = newView;

      // Determine our role in the new view
      boolean wasPrimary = this.isPrimary;
      Address oldBackup = this.previousView.backup();

      this.isPrimary = address().equals(currentView.primary());
      this.isBackup = address().equals(currentView.backup());

      if (isPrimary && currentView.backup() != null) {
        if (oldBackup == null || !currentView.backup().equals(oldBackup)) {
          stateTransferring = true;

          System.out.println(
              String.format(
                  "[%s]init state transfer to [%s]: %d",
                  address().toString(), this.currentView.backup().toString(), newView.viewNum()));
          send(
              new StateTransfer(this.amoApp, this.currentView.viewNum()),
              this.currentView.backup());
          set(
              new StateTransferTimer(this.currentView.viewNum()),
              StateTransferTimer.STATE_TRANSFER_MILLIS);
        }
      }

      if (wasPrimary && !isPrimary) {
        inflightOp = null;
        inflightOpClient = null;
        stateTransferring = false;
      }
    }
  }

  // Your code here...
  private void handleForward(Forward m, Address sender) {
    if (m.viewNum() != this.currentView.viewNum() || !this.isBackup) {
      return;
    }

    System.out.println(
        String.format(
            "[%s]forward from primary[%s]: %d",
            address().toString(), sender.toString(), m.command().sequenceNum()));
    this.amoApp.execute(m.command());
    send(new ForwardAck(m.command(), currentView.viewNum()), sender);
  }

  private void handleForwardAck(ForwardAck m, Address sender) {
    if (inflightOp != null
        && m.command().equals(inflightOp)
        && m.viewNum() == currentView.viewNum()) {
      System.out.println(
          String.format(
              "[%s]forwardAck from backup[%s]: %d",
              address().toString(), sender.toString(), m.command().sequenceNum()));
      AMOResult result = this.amoApp.execute(inflightOp);
      send(new Reply(result), inflightOpClient);

      inflightOp = null;
      inflightOpClient = null;
    }
  }

  private void handleStateTransfer(StateTransfer m, Address sender) {
    if (m.viewNum() != this.currentView.viewNum() || !this.isBackup) {
      return;
    }
    // System.out.println(
    //     String.format("[%s]handling state transfer: %d", address().toString(), m.viewNum()));
    // var ret = m.application().execute(new AMOCommand(new Get("a"), 1, "123"));
    // if (ret.result() instanceof GetResult) {
    //   var rawRet = (GetResult) ret.result();
    //   System.out.println(
    //       String.format(
    //           "[%s]after state transfer: %d, %s",
    //           address().toString(), m.viewNum(), rawRet.value()));
    // }

    if (stateTransferReceivedForView != currentView.viewNum()) {
      this.amoApp = m.application();
      stateTransferReceivedForView = currentView.viewNum();
      send(new StateTransferAck(currentView.viewNum()), sender);
    } else {
      send(new StateTransferAck(currentView.viewNum()), sender);
    }
  }

  private void handleStateTransferAck(StateTransferAck m, Address sender) {
    if (m.viewNum() == currentView.viewNum() && stateTransferring) {
      System.out.println(
          String.format(
              "[%s]handle state transfer ack from [%s]: %d",
              address().toString(), sender.toString(), m.viewNum()));
      stateTransferring = false;
    }
  }

  /* -----------------------------------------------------------------------------------------------
   *  Timer Handlers
   * ---------------------------------------------------------------------------------------------*/
  private void onPingTimer(PingTimer t) {
    // Your code here...
    if (this.stateTransferring) {
      send(new Ping(previousView.viewNum()), viewServer);
    } else {
      send(new Ping(currentView.viewNum()), viewServer);
    }

    set(t, PingTimer.PING_MILLIS);
  }

  // Your code here...
  private void onForwardRetryTimer(ForwardRetryTimer t) {
    // Retry forwarding if still have the same inflight operation
    if (inflightOp != null && t.command().equals(inflightOp) && currentView.backup() != null) {
      // System.out.println(
      //     String.format(
      //         "[%s]retry forward to backup[%s]: %d",
      //         address().toString(), currentView.backup().toString(), inflightOp.sequenceNum()));
      if (!this.stateTransferring) {
        send(new Forward(inflightOp, currentView.viewNum()), currentView.backup());
      }

      set(t, ForwardRetryTimer.FORWARD_RETRY_MILLIS);
    }
  }

  private void onStateTransferTimer(StateTransferTimer t) {
    if (this.stateTransferring && t.viewNum() == this.currentView.viewNum()) {
      send(new StateTransfer(this.amoApp, this.currentView.viewNum()), this.currentView.backup());
      set(t, StateTransferTimer.STATE_TRANSFER_MILLIS);
    }
  }

  /* -----------------------------------------------------------------------------------------------
   *  Utils
   * ---------------------------------------------------------------------------------------------*/
  // Your code here...
  private String checkKey(AMOApplication<Application> app, String k) {
    var ret = app.execute(new AMOCommand(new Get(k), 1, "123"));
    if (ret.result() instanceof GetResult) {
      var rawRet = (GetResult) ret.result();
      return rawRet.value();
    }
    return "";
  }
}
