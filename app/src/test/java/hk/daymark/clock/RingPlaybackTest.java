package hk.daymark.clock;

import android.content.Context;
import android.media.MediaPlayer;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.List;

import hk.daymark.clock.data.Prefs;
import hk.daymark.clock.model.Ticket;
import hk.daymark.clock.system.AlarmLog;

import static org.junit.Assert.*;

public class RingPlaybackTest {
    private static final float EPSILON = 0.0001f;
    private final TestService service = new TestService();

    @Rule public TemporaryFolder logFolder = new TemporaryFolder();

    @Before public void setUpLogs() {
        service.filesDir = logFolder.getRoot();
    }

    private static Ticket ticket(String token, int volume) {
        Ticket ticket = new Ticket();
        ticket.token = token;
        ticket.volume = volume;
        ticket.started = 1_700_000_000_000L;
        return ticket;
    }

    private static final class TestService extends RingService {
        long now = 90_000L;
        long preparationMs;
        long startupMs;
        String mode = Prefs.CRESCENDO_ON;
        boolean failStart;
        Player player;
        File filesDir;

        @Override public Context createDeviceProtectedStorageContext() {
            return this;
        }

        @Override public File getFilesDir() {
            return filesDir;
        }

        @Override long playbackClockMs() {
            return now;
        }

        @Override void startAudioFor(Ticket ticket) {
            now += preparationMs;
            player = new Player();
            startPreparedAudio(ticket, player, mode);
        }

        void advance(long millis) {
            now += millis;
            advanceCrescendo();
        }

        final class Player extends MediaPlayer {
            float gain = Float.NaN;
            float gainAtStart;
            int volumeWrites;
            boolean released;

            @Override public void setVolume(float left, float right) {
                assertFalse(released);
                assertEquals(left, right, 0f);
                gain = left;
                volumeWrites++;
            }

            @Override public void start() {
                if (failStart) throw new IllegalStateException();
                gainAtStart = gain;
                now += startupMs;
            }

            @Override public void release() {
                released = true;
            }
        }
    }

    @Test public void slowPreparationAndStartupLeaveFifteenSecondsOfCrescendo() {
        service.preparationMs = 20_000;
        service.startupMs = 8_000;
        service.syncAudio(ticket("first", 75));
        TestService.Player player = service.player;
        assertEquals(0.0375f, player.gainAtStart, EPSILON);

        service.advance(7_500);
        assertEquals(0.75f * (float) Math.sqrt(0.05), player.gain, EPSILON);
        List<String> startLog = AlarmLog.readLines(service);
        assertEquals(1, startLog.size());
        assertTrue(startLog.get(0).contains("startGain=0.0375"));
        service.advance(7_500);
        assertEquals(0.75f, player.gain, EPSILON);
        int writes = player.volumeWrites;
        service.advance(5_000);
        assertEquals(writes, player.volumeWrites);
        List<String> log = AlarmLog.readLines(service);
        assertEquals(2, log.size());
        assertTrue(log.get(1).contains("elapsedMs=15000 gain=0.75"));
        assertTrue(log.get(1).contains("status=complete"));
    }

    @Test public void repeatedSyncForSameTicketContinuesTheOriginalRamp() {
        Ticket leader = ticket("first", 75);
        service.syncAudio(leader);
        TestService.Player player = service.player;
        service.advance(5_000);
        service.syncAudio(leader.copy());
        assertSame(player, service.player);
        service.advance(2_500);
        assertEquals(0.75f * (float) Math.sqrt(0.05), player.gain, EPSILON);
    }

    @Test public void queuedTicketStartsItsOwnRampWhenItBecomesAudible() {
        Ticket queued = ticket("second", 25);
        service.syncAudio(ticket("first", 75));
        TestService.Player first = service.player;
        service.advance(30_000);

        service.syncAudio(queued);
        assertTrue(first.released);
        assertEquals(0.0125f, service.player.gainAtStart, EPSILON);
        service.advance(7_500);
        assertEquals(0.25f * (float) Math.sqrt(0.05), service.player.gain, EPSILON);
        service.advance(7_500);
        assertEquals(0.25f, service.player.gain, EPSILON);
    }

    @Test public void disablingCrescendoDuringHandoffStartsAtTheTargetGain() {
        service.syncAudio(ticket("first", 75));
        service.advance(1_000);
        service.mode = Prefs.CRESCENDO_OFF;
        service.syncAudio(ticket("second", 25));
        TestService.Player player = service.player;
        assertEquals(0.25f, player.gainAtStart, EPSILON);
        service.advance(1_000);
        assertEquals(1, player.volumeWrites);
        service.syncAudio(null);
        service.advance(15_000);
        assertTrue(player.released);
        assertEquals(1, player.volumeWrites);
        List<String> log = AlarmLog.readLines(service);
        assertEquals(3, log.size());
        assertTrue(log.get(1).contains("status=stopped"));
        assertTrue(log.get(2).contains("startGain=0.25"));
    }

    @Test public void failedStartReleasesPlayerAndSameTicketCanRetry() {
        Ticket leader = ticket("retry", 75);
        service.failStart = true;
        service.syncAudio(leader);
        TestService.Player failed = service.player;
        assertTrue(failed.released);
        service.advance(5_000);
        List<String> log = AlarmLog.readLines(service);
        assertEquals(1, log.size());
        assertTrue(log.get(0).contains("ok=false"));

        service.failStart = false;
        service.syncAudio(leader.copy());
        assertNotSame(failed, service.player);
        assertEquals(0.0375f, service.player.gainAtStart, EPSILON);
    }
}
