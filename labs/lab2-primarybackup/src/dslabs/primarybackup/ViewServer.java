package dslabs.primarybackup;

import static dslabs.primarybackup.PingCheckTimer.PING_CHECK_MILLIS;

import dslabs.framework.Address;
import dslabs.framework.Node;
import java.util.HashSet;
import java.util.Set;
import lombok.EqualsAndHashCode;
import lombok.ToString;

@ToString(callSuper = true)
@EqualsAndHashCode(callSuper = true)
class ViewServer extends Node {
  static final int STARTUP_VIEWNUM = 0;
  private static final int INITIAL_VIEWNUM = 1;

  // Your code here...
  private View currentView;
  private boolean currentViewAcknowledged;
  private Set<Address> currentPeriodPings;

  /* -----------------------------------------------------------------------------------------------
   *  Construction and Initialization
   * ---------------------------------------------------------------------------------------------*/
  public ViewServer(Address address) {
    super(address);
  }

  @Override
  public void init() {
    set(new PingCheckTimer(), PING_CHECK_MILLIS);
    // Your code here...
    currentView = new View(STARTUP_VIEWNUM, null, null);
    currentViewAcknowledged = false;
    currentPeriodPings = new HashSet<>();
  }

  /* -----------------------------------------------------------------------------------------------
   *  Message Handlers
   * ---------------------------------------------------------------------------------------------*/
  private void handlePing(Ping m, Address sender) {
    // Your code here...
    currentPeriodPings.add(sender);
    if (sender.equals(currentView.primary()) && m.viewNum() == currentView.viewNum()) {
      currentViewAcknowledged = true;
    }

    if (currentView.viewNum() == STARTUP_VIEWNUM) {
      currentView = new View(INITIAL_VIEWNUM, sender, null);
      currentViewAcknowledged = false;
    } else if (currentViewAcknowledged && currentView.backup() == null) {
      Address newBackup = findAvailableIdleServer();
      if (newBackup != null) {
        currentView = new View(currentView.viewNum() + 1, currentView.primary(), newBackup);
        currentViewAcknowledged = false;
      }
    }
    send(new ViewReply(currentView), sender);
  }

  private void handleGetView(GetView m, Address sender) {
    // Your code here...
    send(new ViewReply(currentView), sender);
  }

  /* -----------------------------------------------------------------------------------------------
   *  Timer Handlers
   * ---------------------------------------------------------------------------------------------*/
  private void onPingCheckTimer(PingCheckTimer t) {
    // Your code here...
    if (currentViewAcknowledged) {
      tryViewChange();
    }
    currentPeriodPings = new HashSet<>();
    set(t, PING_CHECK_MILLIS);
  }

  /* -----------------------------------------------------------------------------------------------
   *  Utils
   * ---------------------------------------------------------------------------------------------*/
  // Your code here...

  private void tryViewChange() {
    boolean primaryAlive =
        currentView.primary() != null && currentPeriodPings.contains(currentView.primary());
    boolean backupAlive =
        currentView.backup() != null && currentPeriodPings.contains(currentView.backup());
    if (primaryAlive && backupAlive) {
      return;
    }

    if (!primaryAlive && backupAlive) {
      Address newPrimary = currentView.backup();
      Address newBackup = findAvailableIdleServer();
      currentView = new View(currentView.viewNum() + 1, newPrimary, newBackup);
      currentViewAcknowledged = false;
    } else if (!backupAlive) {
      Address newBackup = findAvailableIdleServer();
      if (newBackup != null) {
        currentView = new View(currentView.viewNum() + 1, currentView.primary(), newBackup);
        currentViewAcknowledged = false;
      } else if (currentView.backup() != null) {
        currentView = new View(currentView.viewNum() + 1, currentView.primary(), null);
        currentViewAcknowledged = false;
      }
    }
  }

  private Address findAvailableIdleServer() {
    for (Address server : currentPeriodPings) {
      if (!server.equals(currentView.primary()) && !server.equals(currentView.backup())) {
        return server;
      }
    }
    return null;
  }
}
