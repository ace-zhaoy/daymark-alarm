package hk.daymark.clock.ui;

import org.junit.Test;

import hk.daymark.clock.MainActivity;
import hk.daymark.clock.model.Leave;
import hk.daymark.clock.model.State;

import static org.junit.Assert.*;

public class SharedLeaveEditTest {
    private static final class Host extends MainActivity {
        State current = new State();
        State saved;

        @Override public State state() { return current; }
        @Override public boolean saveAndReconcileKeepingAnchor(Object tag, java.util.function.Predicate<State> edit) {
            if (!edit.test(current)) return false;
            saved = current.copy();
            return true;
        }
        @Override public void popScreen() {}
        @Override public void showToast(String text) {}
    }

    @Test
    public void saveButtonUpdatesReloadedLeaveById() {
        Host host = new Host();
        Leave selected = new Leave("first", "2026-12-08", "2026-12-10", "Holiday");
        host.current.shared.add(selected);
        host.current.shared.add(new Leave("second", selected.from, selected.to, "Leave"));
        HolidaysTab.EditLeaveScreen screen = new HolidaysTab.EditLeaveScreen(host, selected, null, null);

        // onResume replaces the model; the open form still holds the user's values.
        host.current = host.current.copy();
        Leave reloaded = host.current.shared.get(0);
        reloaded.from = reloaded.to = "2026-12-07";
        reloaded.name = "Leave";
        screen.saveLeave();

        assertNotNull(host.saved);
        assertEquals("2026-12-08", host.saved.shared.get(0).from);
        assertEquals("2026-12-10", host.saved.shared.get(0).to);
        assertEquals("Holiday", host.saved.shared.get(0).name);
        assertEquals("Leave", host.saved.shared.get(1).name);
    }

    @Test
    public void savingAfterDeletionDoesNotRecreateTheLeave() {
        Host host = new Host();
        Leave deleted = new Leave("gone", "2026-12-07", "2026-12-07", "Leave");
        host.current.shared.add(deleted);
        HolidaysTab.EditLeaveScreen screen = new HolidaysTab.EditLeaveScreen(host, deleted, null, null);
        host.current = new State();

        screen.saveLeave();
        assertNull(host.saved);
        assertTrue(host.current.shared.isEmpty());
    }

    @Test
    public void aMissingSharedLeaveListIsTreatedAsAnAbsentRecord() {
        State state = new State();
        state.shared = null;
        assertFalse(state.updateSharedLeave("missing", "2026-12-07", "2026-12-07", "Leave"));
    }
}
