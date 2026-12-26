package bg.znestorov.sofbus24.automation;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;

import bg.znestorov.sofbus24.entity.StationEntity;
import bg.znestorov.sofbus24.virtualboards.VirtualBoardsLine;

/**
 * Load the virtual boards and keep them for a short time, so the SKGT site is not
 * overloaded from repeated queries. The queries for the same stop share a single request.
 */
class VirtualBoardsCache {

    /**
     * It should be less than a minute, so the minutes from the response are still correct
     */
    static final long EXPIRATION_MS = 30 * 1000;

    private final Map<String, FutureTask<Board>> boards = new HashMap<>();
    private final Loader loader;
    private final Executor executor;
    private final Clock clock;

    VirtualBoardsCache(Loader loader, Executor executor, Clock clock) {
        this.loader = loader;
        this.executor = executor;
        this.clock = clock;
    }

    /**
     * Get the virtual board of the stop, without waiting for it
     */
    Future<Board> getBoard(final StationEntity station) {

        FutureTask<Board> board;
        synchronized (boards) {
            removeExpiredBoards();

            board = boards.get(station.getNumber());
            if (board != null) {
                return board;
            }

            board = new FutureTask<>(new Callable<Board>() {
                @Override
                public Board call() throws Exception {
                    List<VirtualBoardsLine> lines = loader.load(station);
                    return new Board(clock.now(), lines);
                }
            });
            boards.put(station.getNumber(), board);
        }

        executor.execute(board);
        return board;
    }

    /**
     * Remove the old and the failed boards (those that are still loading are not touched)
     */
    private void removeExpiredBoards() {
        Iterator<FutureTask<Board>> iterator = boards.values().iterator();
        while (iterator.hasNext()) {
            FutureTask<Board> board = iterator.next();
            if (board.isDone() && isExpired(board)) {
                iterator.remove();
            }
        }
    }

    private boolean isExpired(Future<Board> board) {
        try {
            // The second check is needed in case the clock is moved backwards
            long age = clock.now() - board.get().loadedAt;
            return age >= EXPIRATION_MS || age < 0;
        } catch (ExecutionException e) {
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return true;
        }
    }

    interface Loader {
        List<VirtualBoardsLine> load(StationEntity station) throws Exception;
    }

    interface Clock {
        long now();
    }

    static class Board {

        final long loadedAt;
        final List<VirtualBoardsLine> lines;

        Board(long loadedAt, List<VirtualBoardsLine> lines) {
            this.loadedAt = loadedAt;
            this.lines = lines;
        }
    }

}
