package example.game;

import example.domain.game.*;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;


public class Game {
    private static final Random rg = new Random();
    private static final int NUM_HEALTH = 20;
    private final Map<Item, Location> itemLocation;
    private final Map<Player, Location> playerLocation;
    private final Map<Player, Integer> playerHealth;
    private final Map<Player, Integer> playerGold;
    private final Cave cave;
    private final List<String> ranking = new ArrayList<>();
    private int turnCounter = 0;


    public Map<Player, Integer> playerHealth() {
        return Collections.unmodifiableMap(playerHealth);
    }

    public Map<Player, Integer> playerGold() {
        return Collections.unmodifiableMap(playerGold);
    }

    public Map<Player, Location> playerLocation() {
        return Collections.unmodifiableMap(playerLocation);
    }

    public Map<Item, Location> itemLocation() {
        return Collections.unmodifiableMap(itemLocation);
    }

    public Cave cave() {
        return cave;
    }

    public Game(Cave cave) {
        this.cave = cave;
        this.playerLocation = new HashMap<>();
        this.itemLocation = new HashMap<>();
        this.playerHealth = new HashMap<>();
        this.playerGold = new HashMap<>();
        for (int i = 0; i < NUM_HEALTH; i++) {
            add(new Item.Health(i , ThreadLocalRandom.current().nextInt(33)), this::randomLocation);
        }
    }

    public void render() {
        final var tbl = new char[cave.columns() * cave.rows()];
        for (int row = 0; row < cave.rows(); row++) {
            for (int column = 0; column < cave.columns(); column++) {
                if (cave.rock(row, column)) {
                    tbl[row * cave.columns() + column] = 'X';
                } else {
                    tbl[row * cave.columns() + column] = ' ';
                }
            }
        }

        for (final var entry : playerLocation.entrySet()) {
            final var location = entry.getValue();
            tbl[location.row() * cave.columns() + location.column()] = switch (entry.getKey()) {
                case Player.HumanPlayer p -> p.name().charAt(0);
                case Player.Dragon ignored -> 'D';
            };
        }

        for (final var entry : itemLocation.entrySet()) {
            final var location = entry.getValue();
            tbl[location.row() * cave.columns() + location.column()] = switch (entry.getKey()) {
                case Item.Gold ignored -> 'G';
                case Item.Health ignored -> 'H';
            };
        }

        for (int row = 0; row < cave.rows(); row++) {
            for (int column = 0; column < cave.columns(); column++) {
                System.out.print(tbl[row * cave.columns() + column]);
            }
            System.out.println();
        }
    }

    public void add(Item entity, Supplier<Location> generateLocation) {
        for (; ; ) {
            final var location = generateLocation.get();

            if (itemLocation.containsValue(location)) {
                continue;
            }

            if (playerLocation.containsValue(location)) {
                continue;
            }

            itemLocation.put(entity, location);

            return;
        }
    }

    public void add(Player entity, Supplier<Location> generateLocation) {
        for (; ; ) {
            final var location = generateLocation.get();

            if (itemLocation.containsValue(location)) {
                continue;
            }

            if (playerLocation.containsValue(location)) {
                continue;
            }

            playerLocation.put(entity, location);
            if (entity instanceof Player.HumanPlayer player) {
                playerHealth.put(player, 100);
                playerGold.put(player, 0);
            }

            return;
        }
    }

    public Location randomLocation() {
        for (; ; ) {
            final var row = rg.nextInt(cave.rows());
            final var column = rg.nextInt(cave.columns());
            if (cave.rock(row, column)) {
                continue;
            }

            return new Location(row, column);
        }
    }

    public void step(Collection<Action> commands) {
        playerHealth.forEach((player, health) -> {
            int gold = playerGold.getOrDefault(player, 0);
            System.out.println("- " + player + " | HP: " + health + " | Gold: " + gold);
        });
        turnCounter++;

        // make sure there is only one command per player
        final var filtered = commands.stream().collect(Collectors.groupingBy(Action::player)).entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, entry -> entry.getValue().getFirst()));

        // apply commands to player locations
        final var moved = playerLocation.entrySet().stream()
                .map(entry -> {
                    final var action = filtered.get(entry.getKey());
                    if (action == null) {
                        return entry;
                    }

                    final var next = move(entry.getValue(), action);

                    if (next.row() < 0 || next.row() >= cave.rows() ||
                            next.column() < 0 || next.column() >= cave.columns() ||
                            cave.rock(next.row(), next.column())) {
                        if (entry.getKey() instanceof Player.HumanPlayer player) {
                            int gold = playerGold.get(player);
                            playerGold.put(player, Math.max(0, gold - 5));
                        }

                        return entry;
                    }

                    return Map.entry(entry.getKey(), next);
                })
                .collect(Collectors.groupingBy(Map.Entry::getValue));

        // fight and collect gems
        moved.forEach((key, value) -> fight(key, value.stream().map(Map.Entry::getKey).toList()));

        // update locations
        moved.forEach((location, entries) -> entries.forEach(entry -> playerLocation.put(entry.getKey(), entry.getValue())));



        long currentGoldCount = itemLocation.keySet().stream()
                .filter(item -> item instanceof Item.Gold)
                .count();

        // generate golds if below 5 so it permanently stays at lvl 5 if collected successfully

        Set<Integer> currentGoldIds = itemLocation.keySet().stream()
                .filter(item -> item instanceof Item.Gold)
                .map(item -> ((Item.Gold) item).id())
                .collect(Collectors.toSet());

        if (currentGoldCount < 5) {
            int diff = 5 - (int) currentGoldCount;
            for (int i = 0; i < diff; i++) {
                for (int j = 0; j < 5; j++) {
                    if (!currentGoldIds.contains(j)) {
                        generateSingleGold(j);
                    }
                }

            }
        }
        //health generation is deleted due to fight system

        // 5. Permadeath
        List<Player> deadPlayers = playerHealth.entrySet().stream()
                .filter(entry -> entry.getValue() <= 0)
                .map(Map.Entry::getKey)
                .toList();

        for (Player dead : deadPlayers) {
            int deadGold = playerGold.get(dead);
            ranking.addFirst("Player: " + dead + " | gold: " + deadGold);
            playerLocation.remove(dead);
            playerHealth.remove(dead);
            System.out.println("Player " + dead + " died...");
        }

        if (playerLocation.size() == 1 && playerHealth.size() == 1) {

            Player winner = playerLocation.keySet().iterator().next();
            int winnerGold = playerGold.get(winner);
            ranking.addFirst("WINNER: " + winner + " | gold: " + winnerGold);
            playerLocation.clear();
            saveResultToFile();
            System.exit(0);
        }
        if (turnCounter >= 250) {
            System.out.println("Turn limit reached (250). Finalizing game...");

            playerLocation.keySet().forEach(p -> {
                ranking.addFirst("TIME UP - Player: " + p + " | gold: " + playerGold.getOrDefault(p, 0));
            });

            saveResultToFile();
            System.exit(0);
        }

    }

    private void saveResultToFile() {

        DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
        String timestamp = LocalDateTime.now().format(formatter);

        StringBuilder finalReport = new StringBuilder();
        finalReport.append("---Game of: ").append(timestamp).append(" ---\n");

        for (int i = 0; i < ranking.size(); i++) {
            finalReport.append(i + 1).append(". ").append(ranking.get(i)).append("\n");
        }
        finalReport.append("-------------------------------------\n");


        try (java.io.FileWriter fw = new java.io.FileWriter("results.txt", true)) {
            fw.write(finalReport.toString());
            System.out.println("Game done. Results saved.");
        } catch (java.io.IOException e) {
            System.err.println("Error while saving score: " + e.getMessage());
        }
    }

    private void generateSingleGold(int id) {
        add(new Item.Gold(id, ThreadLocalRandom.current().nextInt(60)), this::randomLocation);
    }

    private void fight(Location location, List<Player> players) {
        if (players.isEmpty()) return;

        if (players.size() > 1) {
            Map<Player, Integer> damageTaken = new HashMap<>();
            Map<Player, Integer> goldSpent = new HashMap<>();

            for (Player p1 : players) {
                int p1Gold = playerGold.getOrDefault(p1, 0);
                int p1AttackPower = Math.min(100, p1Gold);
                goldSpent.put(p1, p1AttackPower);

                int totalDmgAgainstP1 = 0;

                for (Player p2 : players) {
                    if (p1.equals(p2)) continue;

                    int p2Gold = playerGold.getOrDefault(p2, 0);
                    int p2AttackPower = Math.min(100, p2Gold);

                    int numberOfTargetsForP2 = players.size() - 1;
                    int dmgFromP2 = (int) Math.floor((double) p2AttackPower / numberOfTargetsForP2);

                    totalDmgAgainstP1 += dmgFromP2;
                }

                boolean instantDeath = (players.size() == 2) && p1Gold > 100 && players.stream()
                        .anyMatch(other -> !other.equals(p1) && playerGold.getOrDefault(other, 0) > 100);

                int finalDmg = instantDeath ? 100 : Math.min(100, totalDmgAgainstP1);
                damageTaken.put(p1, finalDmg);
            }

            for (Player p : players) {
                playerHealth.computeIfPresent(p, (k, hp) -> hp - damageTaken.getOrDefault(p, 0));
                playerGold.computeIfPresent(p, (k, g) -> Math.max(0, g - goldSpent.getOrDefault(p, 0)));
            }
        }

        List<Player> survivors = players.stream()
                .filter(p -> playerHealth.getOrDefault(p, 0) > 0)
                .toList();

        if (survivors.isEmpty()) return;

        double totalSurvivorsHp = survivors.stream().mapToDouble(p -> playerHealth.getOrDefault(p, 0)).sum();
        List<Item> itemsAtLoc = itemLocation.entrySet().stream()
                .filter(e -> e.getValue().equals(location))
                .map(Map.Entry::getKey).toList();

        for (Item item : itemsAtLoc) {
            for (Player survivor : survivors) {
                double myHp = playerHealth.getOrDefault(survivor, 0);
                double share = myHp / totalSurvivorsHp;

                if (item instanceof Item.Gold g) {
                    int gainedGold = (int) Math.floor(g.value() * share);
                    playerGold.compute(survivor, (k, v) -> (v == null ? 0 : v) + gainedGold);
                } else if (item instanceof Item.Health h) {
                    int gainedHealth = (int) Math.floor(h.value() * share);
                    playerHealth.compute(survivor, (k, v) -> Math.min(100, (v == null ? 0 : v) + gainedHealth));
                }
            }
            itemLocation.remove(item);
        }
    }

    private Location move(Location value, Action action) {
        return switch (action.direction()) {
            case Up -> new Location(value.row() - 1, value.column());
            case Down -> new Location(value.row() + 1, value.column());
            case Left -> new Location(value.row(), value.column() - 1);
            case Right -> new Location(value.row(), value.column() + 1);
        };
    }

    public Integer health(Player.HumanPlayer player) {
        return playerHealth.get(player);
    }

    public Integer gold(Player.HumanPlayer player) {
        return playerGold.get(player);
    }
}