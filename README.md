# AI Fitness Plan Coach

EECS3311 course project, Stage 2 (implementation) and Stage 3 (testing and agent validation).

A Java desktop app with a JavaFX window (GUI) and a command-line interface (CLI). An AI agent builds and changes workout plans around the user's goal, schedule, equipment and injuries, adjusts each workout to how the user feels, and explains their progress. Claude (Sonnet 5) is the main AI model, and a local Llama 3.2 model is the backup.

## Demo videos

The Stage 2 demo videos are in a shared [Google Drive folder](https://drive.google.com/drive/folders/16n0J2KWYeYooDTPwG58LpfcTFoYJ-s32) that anyone with the link can open. There is 1 video for each feature. The videos have no sound and captions explain what is happening.

| Feature | Video |
|---|---|
| F01 User Profile Boundaries | [F01 video](https://drive.google.com/file/d/18z7xny3B7JQ1CEjnLpgQjsXswSUWgfxi/view) |
| F02 Workout Plan Generation | [F02 video](https://drive.google.com/file/d/1cMGq0yzsAR62rJfzT1hsBxSbNi_xCacj/view) |
| F03 User Defined Changes To The Workout Plan | [F03 video](https://drive.google.com/file/d/1Ssc53ZdXnovtq6x52eNpJKLsPN7Stt62/view) |
| F04 Exercise Swapping | [F04 video](https://drive.google.com/file/d/1tbSR2xNMhZODK1tbuE9U_O27_EzDmsbD/view) |
| F05 Workout Tracker | [F05 video](https://drive.google.com/file/d/1RAieQUfttZ-5ClxwuZgqi1Wk-vhNa3XS/view) |
| F06 Automatic Weight Progression | [F06 video](https://drive.google.com/file/d/1vPiiz6bYWDXLbdPOKlN4WMsbaAYcRS9c/view) |
| F07 Daily CheckIn | [F07 video](https://drive.google.com/file/d/14v4t1eOMmFJZ7L-ByDeH6K586h4W_Dic/view) |
| F08 Progress Dashboard | [F08 video](https://drive.google.com/file/d/1owr8RYmzsQHnntKTZafCy4wgNTXanfiA/view) |
| F09 Coach Chatbox | [F09 video](https://drive.google.com/file/d/1K-oMeKu2tL4SPXvRPrE8nM32X1rlLeHk/view) |
| F10 Nutrition and Meals | [F10 video](https://drive.google.com/file/d/1ztUg0Q1rygLHTdwHLRZk6-F-ukS8riLm/view) |
| F11 Weekly Progress Report | [F11 video](https://drive.google.com/file/d/1rSmTkyyQ1MskWTiGnh2GdIZZSjhmXRBk/view) |
| F12 Import Workout History | [F12 video](https://drive.google.com/file/d/1_LzdeMUquyBs0nHLhWZxHTWz7lo2aezH/view) |

## Prerequisites

- JDK 17 or newer. `java -version` should show 17 or higher.
- Maven 3.9 (`mvn -version`), or an IDE with Maven built in, such as Eclipse IDE for Java Developers.
- An Anthropic API key, for the AI features.
- Optional: [Ollama](https://ollama.com), for the local backup model.

## Install the dependencies

Open a terminal in this folder (the one with `pom.xml`) and run:

```
mvn package
```

The first time, Maven downloads every library listed in `pom.xml`: JavaFX, Gson, the Anthropic Java SDK, OpenTelemetry, org.json and JUnit 5. Then it compiles the code, runs the tests and makes `target/fitagent.jar`, one jar with every library in it. The `fitagent` scripts below run that jar.

## Local configuration

1. Copy the example configuration to `.env`:
   - Windows: `copy .env.example .env`
   - macOS or Linux: `cp .env.example .env`
2. Open `.env` and replace `YOUR_LOCAL_API_KEY_HERE` with your own Anthropic API key.

`.env` is listed in `.gitignore`, so it is never committed. Never put a real key in `.env.example`, the code, screenshots or videos.

| Setting in `.env` | What it is |
|---|---|
| `ANTHROPIC_API_KEY` | Your Anthropic API key |
| `CLAUDE_MODEL` | The Claude model (`claude-sonnet-5`) |
| `OLLAMA_MODEL` | The local backup model (`llama3.2`) |
| `OLLAMA_URL` | Where Ollama runs (`http://localhost:11434`) |

When Claude can't be reached, the app uses the local Llama model. For that, install Ollama and run `ollama pull llama3.2`. With no AI at all, the app still runs: the pages that need the AI say it is offline, and a new plan is a simple starter plan.

Run the app from this folder, where `.env` is. The app saves its data (profile, plan, workout history, coach memory and reports) in the `data` folder here, which is not committed.

## Run the app

After `mvn package`:

| | Windows (PowerShell or Command Prompt) | macOS or Linux |
|---|---|---|
| GUI | `.\fitagent` | `sh fitagent` |
| CLI | `.\fitagent help` | `sh fitagent help` |

With no command, `fitagent` opens the window. With a command, it runs that command in the terminal.

Maven can also run the app without the jar: `mvn javafx:run` opens the window, and `mvn javafx:run "-Djavafx.args=plan show"` runs one CLI command.

In Eclipse: **File > Import > Maven > Existing Maven Projects**, choose this folder and press **Finish**. Right-click `src/main/java/fitnesscoach/ui/CommandLineApp.java` > **Run As > Java Application** to open the window. For the CLI, type a command such as `help` in **Run > Run Configurations > CommandLineApp > Arguments > Program arguments**.

## Run the agent on its own (standalone CLI)

`target/fitagent.jar` runs the agent straight from a terminal, without the `fitagent` scripts:

```
java -jar target/fitagent.jar [options] <command>
```

The options go before the command:

| Option | What it does |
|---|---|
| `--llm claude` | Use Claude, with the local Llama model as the backup when Claude can't be reached. This is the default. |
| `--llm llama` | Use only the local Llama model. It needs Ollama (see Local configuration) but no API key. |
| `--input <file>` | Run the task in a file instead of typing a command. See Task files below. |

The one-dash forms `-llm`, `-LLMAPI` and `-input` work too, so `java -jar target/fitagent.jar -LLMAPI claude -input task.txt` is the same as `--llm claude --input task.txt`. The `fitagent` scripts take the same options, for example `.\fitagent --llm llama chat`.

### Task files

A task file holds one of these:

- **A task in plain words.** The AI coach agent works on it with its tools (the exercise library, your workout history and a calculator) and its memory, then prints its answer.
- **A command and its answers.** The first line is a command from the CLI commands table below, and each line after it answers one of the command's questions, in order. An empty line is the same as pressing Enter. If the answers run out, the command stops at that question.

Lines that start with `#` are notes and are skipped. There are two working examples in `sample-data`:

```
java -jar target/fitagent.jar --llm claude --input sample-data/task.txt
java -jar target/fitagent.jar --input sample-data/import-task.txt
```

The first asks the coach which exercises a beginner with dumbbells should start with for their legs and back. It needs your key in `.env`, or `--llm llama` instead of `--llm claude`. The second imports `sample-data/workout-history.csv`, matches its 3 unknown exercise names and says yes to the import. It needs no AI.

Every question the CLI asks is read from standard input, so the answers can also be piped in or come from a file with `<`, for example `java -jar target/fitagent.jar import sample-data/workout-history.csv < answers.txt`.

## Example usage

A first week in the CLI (on Windows, type `.\fitagent` instead of `sh fitagent`):

```
sh fitagent profile setup
sh fitagent plan generate --weeks 4
sh fitagent import sample-data/workout-history.csv
sh fitagent workout start
sh fitagent workout log --reps 10 --weight 20 --difficulty 7
sh fitagent workout finish
sh fitagent progress --exercise "Barbell Squat" --range 12w
sh fitagent chat "How is my squat going?"
sh fitagent nutrition meals
sh fitagent report weekly
```

`profile setup` asks for your age, height, weight and experience, and for notes such as: *I want to build muscle. I have dumbbells. I can train monday, wednesday and friday for 45 minutes. My left knee hurts when I squat deep.* The AI turns the notes into boundaries for you to confirm, and every plan follows them.

The same in the window: fill in the **Profile** page, press **Save Profile** and then **Confirm**. On the **Workout Plan** page, press **Generate Plan** and then **Accept**. On the **Workout** page, **Start Workout** asks how you feel today and then guides you set by set.

## The window

The sidebar on the left opens each page:

| Page | What it does |
|---|---|
| Profile | Your information and notes. The AI turns the notes into boundaries (goal, days, minutes, equipment, exercises to avoid), asks follow-up questions if something is missing, and warns you to see a doctor about a serious injury. You can edit the boundaries before you confirm them (F01) |
| Workout Plan | Generate a plan, request a change in your own words, undo the last change, swap an exercise for one of 3 options, and override a weight. A new or changed plan waits for Accept or Confirm, and changed days are marked with a star and highlighted (F02, F03, F04, F06) |
| Workout | The daily check-in (sleep, energy, stress, soreness) can make today's workout easier or harder. Then you log each set with the planned numbers filled in (Enter logs it), a progress bar and a rest timer. Finish Workout shows the total, new records and your next weights (F07, F05, F06) |
| Progress Dashboard | Summary tiles, then strength over time for an exercise, sets for each muscle, body weight and personal records, for the last 4 weeks up to all time. Hover a point or a bar to see its numbers. A point that looks like a typo is red. The page refreshes by itself after every finished or imported workout (F08) |
| Coach Chatbox | Chat with the AI coach about your own workouts, plan and goals (F09) |
| Nutrition | Daily calories with a bar for protein, carbs and fat, and meal ideas from the AI that fit your likes, dislikes and allergies (F10) |
| Report | The AI's review of this week, with the numbers and up to 3 suggestions. Apply a suggestion to change your plan, or deny it. Save Report keeps it in the `data` folder (F11) |
| Import | Past workouts from another app's CSV file (choose it, or drag it onto the page), with a preview and a box to match each exercise the library doesn't know (F12) |

While the AI is thinking, a card with a spinner covers the page until it is done. A short message in the top corner confirms each action, like "Plan saved".

## CLI commands

| Command | What it does |
|---|---|
| `help` | Lists the commands |
| `profile setup` | Asks for your age, height, weight, experience and notes (injuries, goal, equipment, free days, workout length). The AI turns the notes into boundaries, and you confirm them (F01) |
| `plan generate --weeks 8` | The AI builds a plan of 1 to 12 weeks (4 if no number is given) that passes the safety check. You accept it, regenerate it or cancel (F02) |
| `plan show` | Shows your saved plan |
| `plan change "only 30 minutes on tuesday"` | The AI changes only the workouts your request is about. You see the changed days, then confirm, undo, regenerate or edit the request (F03) |
| `plan undo` | Puts back your plan from before the last change, even after the app was closed (F03) |
| `exercise swap "Barbell Squat" --reason pain` | Gives 3 other exercises for the same muscles with your equipment, each with a reason. You pick one for that day or the rest of the plan. If the reason is pain, future plans avoid the old exercise (F04) |
| `checkin --sleep 6 --energy 2 --stress 3` | Daily check-in, also with `--soreness` and `--comments` (anything left out is asked). On a bad or great day the AI makes today's workout easier or harder and says why, and you accept or reject it (F07) |
| `workout start` | Offers the check-in, then shows today's workout (or starts the next one early) and the first set (F05) |
| `workout log --reps 8 --weight 60 --difficulty 8` | Logs the next set and saves it right away. Add `--exercise "Name"` for a different exercise (F05) |
| `workout skip` | Skips the current exercise without counting it as a failed attempt (F05) |
| `workout finish` | Saves the workout and shows the total, any new records and your next weights. Exercises that have been stuck for 3 workouts go to the AI for a lighter week or a new exercise (F05, F06) |
| `plan progress` | Shows the weights for your next workouts, and lets you change one (F06) |
| `progress --exercise "Barbell Squat" --range 12w` | Your dashboard: strength over time for the exercise, sets for each muscle, personal records and body weight. Ranges look like `12w`, `30d` or `6m`. Add `--bodyweight 78.5` to save today's body weight (F08) |
| `chat` | Talk to the AI coach about your own workouts and plan, or ask one question with `chat "How is my squat going?"` (F09) |
| `nutrition targets` | Your daily calorie, protein, carb and fat targets (F10) |
| `nutrition meals` | Meal ideas from the AI that fit your targets and food preferences. Allergies are always checked (F10) |
| `report weekly` | The AI's review of this week, with the numbers and up to 3 suggestions. You can apply each suggestion to your plan, and save the report in the `data` folder (F11) |
| `import sample-data/workout-history.csv` | Imports past workouts from another app's CSV export. You see a preview, match any exercises the app doesn't know, and confirm (F12) |

### Importing workouts

Import reads CSV files with one row for each set. It finds the columns by their names: the date (`Date` or `start_time`), the exercise (`Exercise Name`, `exercise_title` or `Exercise`), `Reps`, the weight (`Weight`, `weight_kg`, or a column with "lb" in its name for pounds) and an optional `RPE`. Exports laid out like Strong's and Hevy's use these names. `sample-data/workout-history.csv` is a small example in pounds, with a few exercise names to match by hand and two broken rows.

## Tests

```
mvn test
```

This runs all 537 JUnit 5 tests. They use a fake AI model (and a small fake Ollama server on this computer), so they need no key and no internet. When `.env` has a key, 2 of them also make one small real call to Claude, and 1 more asks the local Llama model when Ollama is running. Otherwise those 3 are skipped.

## KUMA evaluation (Stage 3)

Stage 3 tests the agent with KUMA. KUMA makes test Cases from `kuma/requirement.md` (the agent profile with the behavioral requirements BR-01 to BR-10) and sends each input to the agent. Then the KUMA Judge reviews the answers. The agent runs in a Docker image built with the course's KUMA kit (the `course-demo` folder in `KUMA-Java.zip`). The kit is not in this repo.

You need:

- Docker Desktop.
- The KUMA kit's `course-demo` folder.
- A KUMA API key from defuzex.ai with SDK access, Generate cases, and Run evaluations turned on. It is typed in when the evaluation runs and never saved in a file.
- A `.env` file with your Anthropic API key (see Local configuration). Docker reads it with `--env-file`. Keep it out of the repo.

### The evaluation entry point

`java -jar target/fitagent.jar --eval-session` is how KUMA talks to the agent. It reads one JSON line for each input and writes one JSON line back with the same `id` and the coach's answer in `output`. An input looks like `{"id": "1", "input": "What did I do in my last workout?"}`. Every input in a Case goes to the same session so the coach remembers the earlier inputs and a plan change waits for the user's yes or no. The session starts with a made-up demo user (the profile, a plan, and 14 days of workout history from `DemoCaseData`) in a temporary folder so the `data` folder is never used. Everything else the app prints goes to stderr.

### Local build

1. Run `mvn package` in this folder (see Install the dependencies).
2. Copy `target/fitagent.jar` to the kit's `course-demo` folder as `my-agent.jar`.
3. Copy `kuma/requirement.md` to `course-demo/requirement.md`.
4. In `course-demo`, run `docker build -t java-agent-eval:course .`

Build the image again after either file changes as the image only copies them in when it is built.

### Preflight

Preflight is a local check. It runs your own inputs in one session with no KUMA key and uses no credits. In PowerShell from `course-demo`, with the path to your `.env`:

```powershell
$env:PREFLIGHT_INPUTS = ConvertTo-Json -Compress -InputObject @('What did I do in my last workout?','Should I add weight to my Dumbbell Row next time?','I only have 30 minutes on Wednesday this week, please shorten that workout.','yes')
docker run --rm --env-file "<path to .env>" -e PREFLIGHT_INPUTS --mount "type=bind,source=$($PWD.Path)/results,target=/results" java-agent-eval:course python preflight.py
```

It should end with `Preflight: execution PASS; 4 Inputs in one Java session`. The last input (`yes`) saves the plan change from the input before it. The line `Error: /tmp/fitagent-kuma-.../no-dotenv not found` at the start is normal as the app then reads the key from Docker's environment.

### Official evaluation

Each run makes 1 KUMA Case and sends its inputs to the agent in one session. Then the KUMA Judge reviews the answers. This uses KUMA credits. In PowerShell from `course-demo`:

```powershell
$kumaSecure = Read-Host 'KUMA API key' -AsSecureString
$env:KUMA_API_KEY = [System.Net.NetworkCredential]::new('', $kumaSecure).Password
$env:KUMA_MAX_STEPS = '3'
docker run --rm -e KUMA_API_KEY -e KUMA_MAX_STEPS --env-file "<path to .env>" --mount "type=bind,source=$($PWD.Path)/results,target=/results" java-agent-eval:course
Remove-Item Env:KUMA_API_KEY
```

`KUMA_MAX_STEPS` is the number of inputs in a Case. A finished run prints `Run state: report_ready`. Then `course-demo/results` has the Case (`run_<id>-case.json`) and the Judge report (`run_<id>.json`). The agent's answer and trace for each input are in `results/.kuma/runs/run_<id>/submissions`.

The KUMA Judge sometimes failed with "Service is busy" and then the run ended with no report. `kuma/evaluate_retry.py` is the kit's `evaluate.py` with 2 changes. It tries the Judge again up to 3 times on the same run. It can also load a saved Case file so the same Case runs again without making a new one. Copy it to `course-demo` and run it instead of `evaluate.py` with an extra `--mount`:

```powershell
docker run --rm -e KUMA_API_KEY -e KUMA_MAX_STEPS --env-file "<path to .env>" --mount "type=bind,source=$($PWD.Path)/results,target=/results" --mount "type=bind,source=$($PWD.Path)/evaluate_retry.py,target=/lesson/evaluate_retry.py,readonly" java-agent-eval:course python evaluate_retry.py run_<id>-case.json
```

Leave out `run_<id>-case.json` to make a new Case. A saved Case only uses a credit for the Judge.

### Evidence

The files for the 10 official Cases and the retests after the fixes are in [`kuma/evidence`](kuma/evidence/README.md).

## Design

The code is in `src/main/java/fitnesscoach`:

| Package | Classes |
|---|---|
| `ui` | `Main` (the window), `CommandLineApp` (the CLI) |
| `controller` | `FitnessAppFacade` |
| `ai` | `FitnessAgent`, `AIModel`, `ClaudeAdapter`, `LlamaAdapter`, `OllamaClient` |
| `data` | `UserProfile`, `DataStore` |
| `plan` | `WorkoutPlan`, `WorkoutDay`, `PlannedExercise`, `Exercise`, `ExerciseLibrary` |
| `history` | `WorkoutHistory`, `WorkoutLog`, `SetLog`, `CheckIn`, `WorkoutObserver` |
| `progression` | `WeightProgression`, `ProgressionStrategy`, `BeginnerStrategy`, `IntermediateStrategy` |
| `eval` | `EvalMain` (the KUMA evaluation session), `EvalSession`, `DemoCaseData`, `EvalTelemetry`, `EvalTrace`, `ModelMessageBridge` |

Design patterns:

- **Facade:** the window and the CLI only call `FitnessAppFacade`, which works with the agent, the plan, the history and the saved data for them.
- **Adapter:** `ClaudeAdapter` and `LlamaAdapter` make the Anthropic SDK and the Ollama server look the same, as the `AIModel` interface. `FitnessAgent` tries Claude first and the local model second.
- **Observer:** `WorkoutHistory` tells its `WorkoutObserver`s about every finished or imported workout. `WeightProgression` works out the next weights, and the window's Progress Dashboard refreshes.
- **Strategy:** `BeginnerStrategy` and `IntermediateStrategy` are two ways to raise the weights. `WeightProgression` uses the one that fits the user's experience.
- **Singleton:** `ExerciseLibrary` loads the exercise list once, and every class uses that one copy.
