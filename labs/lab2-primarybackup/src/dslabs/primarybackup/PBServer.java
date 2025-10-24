package dslabs.primarybackup;

import dslabs.atmostonce.AMOApplication;
import dslabs.atmostonce.AMOCommand;
import dslabs.atmostonce.AMOResult;
import dslabs.framework.Address;
import dslabs.framework.Application;
import dslabs.framework.Node;
import lombok.EqualsAndHashCode;
import lombok.ToString;

@ToString(callSuper = true)
@EqualsAndHashCode(callSuper = true)
class PBServer extends Node {
  private final Address viewServer;

  // Your code here...
  private View previousView = new View(ViewServer.STARTUP_VIEWNUM, null, null);
  private View currentView = new View(ViewServer.STARTUP_VIEWNUM, null, null);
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
    if (m.viewNum() != this.currentView.viewNum() || !this.isPrimaryInView(this.currentView)) {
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
      send(new Forward(m.command(), currentView.viewNum()), currentView.backup());
      set(new ForwardRetryTimer(m.command()), ForwardRetryTimer.FORWARD_RETRY_MILLIS);
    } else {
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
      previousView = currentView;
      currentView = newView;

      // Determine our role in the new view
      boolean wasPrimary = this.isPrimaryInView(previousView);
      Address oldBackup = this.previousView.backup();

      if (this.isPrimaryInView(currentView) && currentView.backup() != null) {
        if (oldBackup == null || !currentView.backup().equals(oldBackup)) {
          stateTransferring = true;
          send(
              new StateTransfer(this.amoApp, this.currentView.viewNum()),
              this.currentView.backup());
          set(
              new StateTransferTimer(this.currentView.viewNum()),
              StateTransferTimer.STATE_TRANSFER_MILLIS);
        }
      }

      if (wasPrimary && !this.isPrimaryInView(currentView)) {
        inflightOp = null;
        inflightOpClient = null;
        stateTransferring = false;
      }
    }
  }

  // Your code here...
  private void handleForward(Forward m, Address sender) {
    if (m.viewNum() != this.currentView.viewNum() || !this.isBackupInView(currentView)) {
      return;
    }
    this.amoApp.execute(m.command());
    send(new ForwardAck(m.command(), currentView.viewNum()), sender);
  }

  private void handleForwardAck(ForwardAck m, Address sender) {
    if (inflightOp != null
        && m.command().equals(inflightOp)
        && m.viewNum() == currentView.viewNum()) {
      AMOResult result = this.amoApp.execute(inflightOp);
      send(new Reply(result), inflightOpClient);

      inflightOp = null;
      inflightOpClient = null;
    }
  }

  private void handleStateTransfer(StateTransfer m, Address sender) {
    if (m.viewNum() != this.currentView.viewNum() || !this.isBackupInView(currentView)) {
      return;
    }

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
    if (inflightOp != null && t.command().equals(inflightOp)) {
      if (!this.stateTransferring && currentView.backup() != null) {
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
  private boolean isPrimaryInView(View view) {
    return address().equals(view.primary());
  }

  private boolean isBackupInView(View view) {
    return address().equals(view.backup());
  }
}
