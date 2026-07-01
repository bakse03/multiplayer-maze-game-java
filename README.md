# Multiplayer Maze Game (Client-Server Pipeline)

A robust, multi-threaded, and real-time multiplayer maze game built using a Client-Server architecture in Java 21+. The system utilizes custom virtual threads (`Thread.startVirtualThread`) for simultaneous user state handling, structured JSON communication over TCP, and non-blocking game loops to ensure a smooth gameplay experience.

*Note: While the instruction and evaluation checklist are grounded in academic requirements (AGH University), the entire codebase, architecture loggers, and architectural solutions are designed to mirror industry production standards.*

---

## 🎮 Game Architecture & Protocol Blueprint

The game operates on a persistent **TCP connection** where communication messages are streamed as **single-line JSON strings** terminated by a newline (`\n`). 

### Core Protocol Lifecycle
1. **Authorization:** The client connects and pushes a `Request.Authorize(key)`. The server cross-references it with a dynamic configuration file to reply with `Response.Authorized(player)` or `Response.Unauthorized`.
2. **Map Initialization:** Upon validation, the server broadcasts `Response.StateCave(cave)` allowing clients to capture the coordinate grid topology (`SimpleCave` or cellular-automation driven `DrunkenCave`).
3. **Action Stream (Real-Time loop):**
   * **Inbound:** Clients send directional navigation pulses (`Request.Command(Direction)`).
   * **Outbound:** Every server game tick (configured via a dynamic clock), an aggregated global state update (`Response.StateLocations`) containing current player parameters (`health`, `gold`) and entities matrix positions is broadcasted back to all subscribers.

---

## 🚀 Key Feature Implementations & Requirements Checklist

The project satisfies all Tier levels required for system reliability, strict security, and advanced game balance:

### ⚡ Reliability & Exception Guarding
* **Boundaries Safety:** Patched critical board exceptions. Movement updates verify the target grid space against coordinate thresholds before performing spatial actions; illegal moves outside the coordinate matrix reject player actions.
* **Payload Validation:** The server is highly resilient against transmission corruption. Erroneous, malformed JSON structures or empty payload packets trigger contextual error logs (`logger.error`) rather than interrupting client worker threads or causing thread death.

### ⚔️ Advanced Game Mechanics & Game Balance
* **Asymmetric Cost-Based Movement:** Illegal moves or wall collisions penalize the actor by instantly subtracting `-5 HP` and docking `-5 Gold` (if available), discouraging careless pathfinding loops.
* **Gold-Driven Combat Engine:** When multiple players occupy the same grid location, an advanced, highly tactical combat interaction triggers:
  * Players spend their current gold as **Attack Power** (capped at a max of 100 power).
  * Damage is calculated symmetrically based on opponents' total attack potentials divided across current targets.
  * *Instant Death clause:* If exactly two players clash, and both possess over 100 Gold, a fatal conflict occurs instantly setting both players' internal state to zero.
* **Proportional Loot Sharing:** Items occupying contested victory nodes are split dynamically. Survivors share resources (`Gold`/`Health`) proportionally based on their current health percentages ($share = \frac{myHp}{totalSurvivorsHp}$), with deterministic flooring.
* **Density-Driven Loot Respawn:** The server enforces a constant item density. If the total active gold count falls below `5`, the engine automatically respawns replacement objects dynamically distributed via non-overlapping randomized generators.
* **Permadeath & Match Finalization:** Players whose health drops to $\le 0$ are permanently culled from the arena. The match successfully terminates when either a sole survivor remains, or a global clock limit of **250 game ticks** is reached. Final match metrics and rankings are piped to an external persistent text file (`results.txt`).

---

## 🧠 Smart Autonomous Client (AI Agent)

The client application functions entirely automatically, implementing a safe state-machine heuristic inside its decision loop:

* **Priority 1 (Survival):** If the player's health drops below 100 HP, the pathfinding algorithm overrides all parameters to locate and seek the nearest `Item.Health` entity.
* **Priority 2 (Target Hunting):** If healthy, the agent scans for targets. In an endgame match layout ($\le 2$ players remaining and holding $\ge 200$ Gold) or when encountering an opportunistic nearby target, it initiates a tactical chase. A stagnancy tracker halts hunting if a target remains out of range for more than 3 consecutive turns, preventing infinite loops.
* **Priority 3 (Resource Grabbing):** By default, the client maps a trajectory to the nearest available `Item.Gold`.

> 🗺️ **Pathfinding Backend:** Spatial trajectories are handled via an efficient, non-blocking Breadth-First Search (BFS) solver (`findNextStepSafeBFS`) that maps shortest paths while dynamically treating rocks and opponent locations as solid obstacles.

---

## 📁 Repository Structure

Standard production project structure layout:

```text
applied-java-maze-game/
├── config/
│   └── configuration.json      # JSON file storing authorized player keys and player profile names
├── src/
│   └── main/
│       └── java/
│           └── example/
│               ├── domain/     # Immutable domain models, DTOs, Requests, and Responses records
│               ├── game/       # Core game loop engine, fight mechanics, state ticks, and grid renderers
│               ├── server/     # TCP Multi-threaded server, socket binding, and virtual threads logic
│               ├── Client.java # Autonomous client bot with built-in BFS pathfinding heuristics
│               └── Main.java   # Central server entry point (contains the server's main method)
├── results.txt                 # Automatically appended chronological game reports and scores
└── README.md                   # Project documentation
```
---

## 🛠️ Compilation & Deployment Steps

### Prerequisites
* Java Development Kit (JDK) 21 or newer.
* Library dependencies configured for JSON object mapping (e.g., Jackson Databind) and logging (SLF4J / Logback).

---

### Execution Order (Critical Setup)
To run the simulation and launch the game interface locally, you must spin up the components in the correct chronological order:

#### Step 1: Start the Central Server
Run the Main.java file. This starts the engine, generates the maze structure (DrunkenCave), binds the listener socket to port 8080, and waits for incoming player connections.

#### Step 2: Connect the Autonomous Clients
Once the server log confirms it is running, execute the Client.java file (you can run it multiple times concurrently in separate terminal windows to simulate multiple independent players).

The terminals will instantly display active tracking states, real-time map console rendering ASCII updates, and structural logging logs:

```text
STATISTICS -> HP: 100 | GOLD: 35
Sent move: Right
Received command Request$Command from Player0
