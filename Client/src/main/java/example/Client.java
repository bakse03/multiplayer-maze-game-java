package example;

import com.fasterxml.jackson.databind.ObjectMapper;
import example.domain.Request;
import example.domain.Response;
import example.domain.game.*;
import example.domain.game.DrunkenCave;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.net.Socket;
import java.sql.PreparedStatement;
import java.sql.Time;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

public class Client {
    private static final String HOST = "localhost";
    private static final int PORT = 8080;
    private static final ObjectMapper objectMapper = new ObjectMapper();
    private static final Logger logger = LoggerFactory.getLogger(Client.class);
    private Location lastLocation = null;
    private Location secondLastLocation = null;
    private int oscillationCount = 0;
    // Tracking for the "3-turn chase" rule
    private Player currentChaseTarget = null;
    private int lastChaseDistance = -1;
    private int chaseStagnantTurns = 0;

    public static void main(String[] args) {
        new Client().startClient();
    }

    public void startClient() {
        try (final var socket = new Socket(HOST, PORT);
             final var is = socket.getInputStream();
             final var isr = new InputStreamReader(is);
             final var reader = new BufferedReader(isr);
             final var os = socket.getOutputStream();
             final var osr = new OutputStreamWriter(os);
             final var writer = new BufferedWriter(osr)) {

            logger.info("Connected to server at {}:{}", HOST, PORT);

            {
                final var json = objectMapper.writeValueAsString(new Request.Authorize("key1"));
                writer.write(json);
                writer.newLine();
                writer.flush();
                logger.info("Sent command: {}", json);
            }

            Cave cave = null;
            Player player = null;
            Collection<Response.StateLocations.ItemLocation> itemLocations;
            Collection<Response.StateLocations.PlayerLocation> playerLocations;

            Deque<Location> moves = new LinkedList<>();

            while (!Thread.currentThread().isInterrupted()) {
                final var line = reader.readLine();
                if (line == null) {
                    break;
                }

                final var response = objectMapper.readValue(line, Response.class);
                Player finalPlayer = player;
                Player finalPlayer1 = player;
                switch (response) {
                    case Response.Authorized authorized -> {
                        player = authorized.humanPlayer();
                        logger.info("authorized: {}", authorized);
                    }
                    case Response.Unauthorized unauthorized -> {
                        logger.error("unauthorized: {}", unauthorized);
                        return;
                    }
                    case Response.StateCave stateCave -> {
                        cave = stateCave.cave();
                        logger.info("cave: {}", cave);
                    }
                    case Response.StateLocations stateLocations -> {
                        if (cave != null && finalPlayer != null) {
                            draw(cave, stateLocations.playerLocations(), stateLocations.itemLocations(), finalPlayer);
                            System.out.println("STATISTICS -> HP: " + stateLocations.health() + " | GOLD: " + stateLocations.gold());
                        }
                        Location myLoc = stateLocations.playerLocations().stream()
                                .filter(pl -> pl.entity().equals(finalPlayer1))
                                .map(Response.StateLocations.PlayerLocation::location)
                                .findFirst().orElse(null);

                        if (myLoc != null) {
                            if (secondLastLocation != null && myLoc.equals(secondLastLocation)) {
                                oscillationCount++;
                            } else {
                                oscillationCount = 0;
                            }
                            secondLastLocation = lastLocation;
                            lastLocation = myLoc;
                        }

                        Direction dir = logic(cave, stateLocations.playerLocations(), stateLocations.itemLocations(), finalPlayer, stateLocations.gold(), stateLocations.health());
                        if (oscillationCount >= 5) {
                            oscillationCount = 0;
                            dir = null;
                        }

                        if (dir != null) {
                            Request cmd = new Request.Command(dir);
                            final var cmdJson = objectMapper.writeValueAsString(cmd);
                            writer.write(cmdJson);
                            writer.newLine();
                            writer.flush();
                            logger.info("Sent move: {}", dir);
                        }
                    }
                }
            }
        } catch (IOException e) {
            logger.error("Error in client operation", e);
        } finally {
            logger.info("Client exiting");
        }
    }
    private Direction logic(Cave cave, Collection<Response.StateLocations.PlayerLocation> players,
                            Collection<Response.StateLocations.ItemLocation> items,
                            Player myPlayer, int myGold, int myHealth) {

        Location myLoc = players.stream().filter(pl -> pl.entity().equals(myPlayer))
                .map(Response.StateLocations.PlayerLocation::location).findFirst().orElse(null);
        if (myLoc == null) return null;

        // Find nearest enemy for potential combat
        var nearestEnemy = players.stream().filter(pl -> !pl.entity().equals(myPlayer))
                .min(Comparator.comparingInt(pl -> distance(myLoc, pl.location()))).orElse(null);

        Location target = null;

        // 1. HP MAINTENANCE: Priority one is survival
        if (myHealth < 100) {
            target = items.stream().filter(i -> i.entity() instanceof Item.Health)
                    .map(Response.StateLocations.ItemLocation::location)
                    .min(Comparator.comparingInt(loc -> distance(myLoc, loc))).orElse(null);
        }

        // 2. COMBAT LOGIC: Hunt in Endgame or hit nearby targets
        if (target == null && nearestEnemy != null) {
            int enemyDist = distance(myLoc, nearestEnemy.location());
            boolean isEndgameHunt = (players.size() <= 2 && myGold >= 200);
            boolean isOpportunisticHit = (myGold >= 50 && enemyDist <= 3);

            if (isEndgameHunt || isOpportunisticHit) {
                // Check "3-turn distance" rule to prevent endless chasing
                if (nearestEnemy.entity().equals(currentChaseTarget) && enemyDist == lastChaseDistance) {
                    chaseStagnantTurns++;
                } else {
                    chaseStagnantTurns = 0;
                    currentChaseTarget = nearestEnemy.entity();
                }
                lastChaseDistance = enemyDist;

                if (chaseStagnantTurns < 3) target = nearestEnemy.location();
            }
        }

        // 3. GOLD COLLECTION: Default state
        if (target == null) {
            currentChaseTarget = null; // Reset chase tracking
            target = items.stream().filter(i -> i.entity() instanceof Item.Gold)
                    .map(Response.StateLocations.ItemLocation::location)
                    .min(Comparator.comparingInt(loc -> distance(myLoc, loc))).orElse(null);
        }

        if (target == null) return null;

        // Pathfind: Avoid other players only if they aren't our target
        List<Location> obstacles = new ArrayList<>();
        for (var pl : players) if (!pl.location().equals(target) && !pl.entity().equals(myPlayer)) obstacles.add(pl.location());

        return findNextStepSafeBFS(cave, myLoc, target, obstacles);
    }

    // BFS Pathfinding avoiding rocks and specified obstacles
    private Direction findNextStepSafeBFS(Cave cave, Location start, Location target, List<Location> obstacles) {
        Queue<Location> q = new LinkedList<>();
        Map<Location, Location> parents = new HashMap<>();
        Set<Location> visited = new HashSet<>(obstacles);
        q.add(start); visited.add(start);

        while (!q.isEmpty()) {
            Location curr = q.poll();
            if (curr.equals(target)) {
                Location step = curr;
                while (parents.get(step) != null && !parents.get(step).equals(start)) step = parents.get(step);
                if (step.row() < start.row()) return Direction.Up;
                if (step.row() > start.row()) return Direction.Down;
                if (step.column() < start.column()) return Direction.Left;
                if (step.column() > start.column()) return Direction.Right;
            }
            for (Direction d : Direction.values()) {
                Location next = predictLocation(curr, d);
                if (!isWall(cave, next) && !visited.contains(next)) {
                    visited.add(next); parents.put(next, curr); q.add(next);
                }
            }
        }
        return null;
    }

    private boolean isWall(Cave cave, Location loc) {
        return loc.row() < 0 || loc.row() >= cave.rows() || loc.column() < 0 || loc.column() >= cave.columns() || cave.rock(loc.row(), loc.column());
    }

    private Location predictLocation(Location loc, Direction dir) {
        return switch (dir) {
            case Up -> new Location(loc.row() - 1, loc.column());
            case Down -> new Location(loc.row() + 1, loc.column());
            case Left -> new Location(loc.row(), loc.column() - 1);
            case Right -> new Location(loc.row(), loc.column() + 1);
        };
    }

    private int distance(Location a, Location b) {
        return Math.abs(a.row() - b.row()) + Math.abs(a.column() - b.column());
    }

    private void draw(Cave cave, Collection<Response.StateLocations.PlayerLocation> players,
                      Collection<Response.StateLocations.ItemLocation> items, Player myPlayer) {

        char[] map = new char[cave.rows() * cave.columns()];

        for (int r = 0; r < cave.rows(); r++) {
            for (int c = 0; c < cave.columns(); c++) {
                int index = r * cave.columns() + c;
                map[index] = cave.rock(r, c) ? 'X' : ' ';
            }
        }

        for (var itemLoc : items) {
            int index = itemLoc.location().row() * cave.columns() + itemLoc.location().column();
            if (itemLoc.entity() instanceof Item.Gold) {
                map[index] = 'G';
            } else if (itemLoc.entity() instanceof Item.Health) {
                map[index] = 'H';
            }
        }

        for (var pl : players) {
            int index = pl.location().row() * cave.columns() + pl.location().column();
            map[index] = pl.entity().equals(myPlayer) ? '@' : 'P';
        }

        System.out.print("\033[H\033[2J");
        System.out.flush();
        System.out.println("---------------- TURN ----------------");
        for (int r = 0; r < cave.rows(); r++) {
            for (int c = 0; c < cave.columns(); c++) {
                System.out.print(map[r * cave.columns() + c] + "");
            }
            System.out.println();
        }
    }
}