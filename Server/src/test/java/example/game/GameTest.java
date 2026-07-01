package example.game;

import example.domain.game.*;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import example.domain.configuration.*;
import example.domain.Request;
import example.domain.Response;
import example.server.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.net.Socket;
import java.util.ArrayList;
import java.util.concurrent.Executors;
import java.io.IOException;
import java.nio.file.Path;


public class GameTest {
    private static class EmptyCave implements Cave {
        @Override
        public boolean rock(int row, int column) {
            return false;
        }

        @Override
        public int rows() {
            return Integer.MAX_VALUE;
        }

        @Override
        public int columns() {
            return Integer.MAX_VALUE;
        }
    }

    private static class ClientDummy {

        private final Socket socket;
        private final BufferedReader reader;
        private final BufferedWriter writer;
        private static final ObjectMapper objectMapper = new ObjectMapper();
        public Player.HumanPlayer player;
        public int playerGold;
        public int playerHealth;

        public ClientDummy(String host, int port) {

            try {
                this.socket = new Socket(host, port);

                final var is = socket.getInputStream();
                final var isr = new InputStreamReader(is);
                reader = new BufferedReader(isr);

                final var os = socket.getOutputStream();
                final var osr = new OutputStreamWriter(os);
                writer = new BufferedWriter(osr);

            } catch (IOException e) {
                throw new RuntimeException("Connection failed", e);
            }
        }

        public Thread init(String authorizeKey) {

            // Wyślij Authorize Request
            try {
                final var json = objectMapper.writeValueAsString(new Request.Authorize(authorizeKey));
                writer.write(json);
                writer.newLine();
                writer.flush();

            } catch (IOException e) {
                throw new RuntimeException("Send failed", e);
            }

            // Uruchom wątek nasłuchujący odpowiedzi
            Thread threadHandleResponse = Executors.defaultThreadFactory().newThread(this::handleResponse);
            threadHandleResponse.start();
            return threadHandleResponse;
        }

        private void handleResponse() {
            try {
                while (!Thread.currentThread().isInterrupted()) {
                    final var line = reader.readLine();
                    if (line == null) {
                        break;
                    }

                    final var response = objectMapper.readValue(line, Response.class);
                    switch (response) {
                        case Response.Authorized authorized -> {
                            player = authorized.humanPlayer();
                        }
                        case Response.Unauthorized unauthorized -> {
                            return;
                        }
                        case Response.StateCave stateCave -> {
                        }
                        case Response.StateLocations stateLocations -> {
                            playerGold = stateLocations.gold();
                            playerHealth = stateLocations.health();
                            return;
                        }
                    }
                }
            } catch (IOException e) {
                throw new RuntimeException("Receive failed", e);
            }
        }

    }

    @Test
    public void serverAddsPlayersProperly() throws IOException, InterruptedException {

        String HOST = "localhost";
        int PORT = 8080;
        List<String> KEYS = Arrays.asList("key1", "key2", "key3", "key4");

        final var cave = new SimpleCave(10, 10);
        final var game = new Game(cave);
        final var server = new Server(game, Path.of("config/configuration.json"));
        Thread serverThread = new Thread(() -> server.start(PORT));
        serverThread.start();
        serverThread.sleep(300);    // Daj czas na wystartowanie

        List<ClientDummy> clients = new ArrayList<>();
        List<Thread> threads = new ArrayList<>();

        for (int i = 0; i < 4; i++) {
            ClientDummy client = new ClientDummy(HOST, PORT);
            clients.add(client);
            Thread t = client.init(KEYS.get(i));
            threads.add(t);
        }

        Assertions.assertEquals(4, clients.size());

        for (Thread t : threads) {
            try {
                t.join();
            } catch (InterruptedException e) {
                e.printStackTrace();
            }
        }

        for (int i = 0; i < 4; i++) {
            Assertions.assertNotNull(clients.get(i).player);
            Assertions.assertEquals(clients.get(i).playerGold, game.gold(clients.get(i).player));
            Assertions.assertEquals(clients.get(i).playerHealth, game.health(clients.get(i).player));
        }

    }


    @Test
    public void basic() {
        final var cave = new SimpleCave(20, 20);
        final var game = new Game(cave);

        for (final var s : Arrays.asList("Player 0", "Player 1", "Player 2")) {
            game.add(new Player.HumanPlayer(s), game::randomLocation);
        }

        for (int i = 1; i < 6; i++) {
            game.add(new Item.Gold(i, 10), game::randomLocation);
        }
        game.render();
    }


    @Test
    public void twoPlayersFight() {
        final var cave = new EmptyCave();
        final var game = new Game(cave);

        final var player1 = new Player.HumanPlayer("1");
        final var player2 = new Player.HumanPlayer("2");

        game.add(new Item.Gold(0, 40), () -> new Location(2, 1)); //adds gold

        game.add(player1, () -> new Location(1, 1));
        game.add(player2, () -> new Location(5, 1));

        final var actions = List.of(new Action(player1, Direction.Down), new Action(player2, Direction.Up));

        final var expected = Map.of(player1, new Location(3, 1), player2, new Location(3, 1));
        game.step(actions);
        game.step(actions);

        Assertions.assertEquals(expected, game.playerLocation());
        Assertions.assertEquals(100, game.health(player1));
        Assertions.assertEquals(60, game.health(player2));
        Assertions.assertEquals(0, game.gold(player1));
        Assertions.assertEquals(0, game.gold(player2));
    }


    @Test
    public void onlyOnePlayerMoves() {
        final var cave = new EmptyCave();
        final var game = new Game(cave);

        final var player1 = new Player.HumanPlayer("1");
        final var player2 = new Player.HumanPlayer("2");
        final var health = new Item.Health(0, 10);

        game.add(player1, () -> new Location(1, 1));
        game.add(player2, () -> new Location(3, 1));
        game.add(health, () -> new Location(2, 1));

        final var actions = List.of(new Action(player1, Direction.Down));

        final var expected = Map.of(player1, new Location(3, 1), player2, new Location(3, 1));

        game.step(actions);
        game.step(actions);

        Assertions.assertEquals(expected, game.playerLocation());
        Assertions.assertEquals(100, game.health(player1));
        Assertions.assertEquals(100, game.health(player2));
    }

    @Test
    public void playerMoves() {
        final var cave = new EmptyCave();
        final var game = new Game(cave);

        final var player1 = new Player.HumanPlayer("1");
        final var player2 = new Player.HumanPlayer("2");

        game.add(player1, () -> new Location(1, 1));
        game.add(player2, () -> new Location(3, 1));

        final var actions = List.of(new Action(player1, Direction.Down));
        final var expected = new Location(2, 1);
        game.step(actions);

        Assertions.assertEquals(expected, game.playerLocation().get(player1));
    }

    @Test
    public void playerGetsGold() {
        final var cave = new EmptyCave();
        final var game = new Game(cave);

        final var player1 = new Player.HumanPlayer("1");
        final var player2 = new Player.HumanPlayer("2");
        final var gold1 = new Item.Gold(0, 10);

        game.add(player1, () -> new Location(1, 1));
        game.add(player2, () -> new Location(3, 1));
        game.add(gold1, () -> new Location(2, 1));

        final var actions = List.of(new Action(player1, Direction.Down));
        final var expected = new Location(2, 1);
        game.step(actions);

        Assertions.assertEquals(expected, game.playerLocation().get(player1));
        Assertions.assertEquals(gold1.value(), game.gold(player1));
    }

}