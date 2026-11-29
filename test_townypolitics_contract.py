from pathlib import Path
import hashlib
import unittest
import zipfile

ROOT = Path(__file__).resolve().parent
PLUGIN = ROOT / "tmp" / "towny-politics"


class TownyPoliticsContractTests(unittest.TestCase):
    def read(self, relative):
        return (PLUGIN / relative).read_text(encoding="utf-8")

    def test_standalone_plugin_and_creation_requires_government_menu(self):
        manifest = self.read("src/main/resources/plugin.yml")
        main = self.read("src/main/java/com/towny/politics/TownyPoliticsPlugin.java")
        menu = self.read("src/main/java/com/towny/politics/gui/PoliticsMenu.java")
        self.assertIn("name: TownyPolitics", manifest)
        self.assertIn("depend: [Towny]", manifest)
        self.assertIn("PlayerCommandPreprocessEvent", main)
        self.assertIn("PreNewTownEvent", main)
        self.assertIn("event.setCancelled(true)", main)
        self.assertIn("choose-monarchy", menu)
        self.assertIn("choose-republic", menu)
        self.assertIn("TownyJobs", (ROOT / "src/components/PluginsDownloadHub.tsx").read_text())

    def test_real_time_schedule_and_eligibility_are_configurable(self):
        manager = self.read("src/main/java/com/towny/politics/manager/PoliticsManager.java")
        config = self.read("src/main/resources/config.yml")
        self.assertIn("Duration.ofDays(1).toMillis()", manager)
        self.assertIn('election-interval-days: 14', config)
        self.assertIn('election-duration-days: 3', config)
        self.assertIn('minimum-residence-days-to-run: 14', config)
        self.assertIn("isEligibleCandidate", manager)
        self.assertIn("getJoinedTownAt", manager)

    def test_ballots_are_hidden_until_results_are_announced(self):
        manager = self.read("src/main/java/com/towny/politics/manager/PoliticsManager.java")
        command = self.read("src/main/java/com/towny/politics/command/PoliticsCommand.java")
        menu = self.read("src/main/java/com/towny/politics/gui/PoliticsMenu.java")
        self.assertIn('".election.voted"', manager)
        self.assertIn('".election.ballots"', manager)
        self.assertIn("finishElection", manager)
        self.assertIn("Число голосов по кандидатам скрыто до конца выборов", command)
        self.assertIn("Число голосов будет скрыто до завершения выборов", menu)

    def test_self_presentation_and_candidate_vote_gui_exist(self):
        listener = self.read("src/main/java/com/towny/politics/listener/PoliticsListener.java")
        menu = self.read("src/main/java/com/towny/politics/gui/PoliticsMenu.java")
        manager = self.read("src/main/java/com/towny/politics/manager/PoliticsManager.java")
        self.assertIn("setPresentation", manager)
        self.assertIn("WRITABLE_BOOK", menu)
        self.assertIn("PLAYER_HEAD", menu)
        self.assertIn('case "vote"', listener)
        self.assertIn("onChat", listener)

    def test_admin_can_force_start_end_and_seed_test_scenario(self):
        command = self.read("src/main/java/com/towny/politics/command/PoliticsCommand.java")
        manager = self.read("src/main/java/com/towny/politics/manager/PoliticsManager.java")
        for text in ("start", "end", "cancel", "ballot", "tenure", "presentation", "mayor", "mode", "status", "list"):
            self.assertIn(text, command)
        self.assertIn("startElection(town, true)", command)
        self.assertIn("finishElection(town, true)", command)
        self.assertIn("addTestBallot", manager)

    def test_public_artifacts_are_real_versioned_plugin_jars(self):
        jar = ROOT / "public/TownyPolitics-1.0.1.jar"
        bundle = ROOT / "public/TownyPolitics-v1.0.1-bundle.zip"
        metadata = (ROOT / "src/data/townyPoliticsData.ts").read_text(encoding="utf-8")
        self.assertTrue(jar.is_file())
        self.assertTrue(bundle.is_file())
        digest = hashlib.sha256(jar.read_bytes()).hexdigest()
        self.assertIn(digest, metadata)
        with zipfile.ZipFile(jar) as archive:
            self.assertIn("plugin.yml", archive.namelist())
            self.assertIn("config.yml", archive.namelist())
            self.assertTrue(any(name.endswith("TownyPoliticsPlugin.class") for name in archive.namelist()))
        with zipfile.ZipFile(bundle) as archive:
            self.assertIn("TownyPolitics-1.0.1.jar", archive.namelist())
            self.assertIn("README.md", archive.namelist())

    def test_current_town_leader_can_initiate_three_day_secret_government_referendum(self):
        manager = self.read("src/main/java/com/towny/politics/manager/PoliticsManager.java")
        command = self.read("src/main/java/com/towny/politics/command/PoliticsCommand.java")
        menu = self.read("src/main/java/com/towny/politics/gui/PoliticsMenu.java")
        listener = self.read("src/main/java/com/towny/politics/listener/PoliticsListener.java")
        self.assertIn("Duration.ofDays(3).toMillis()", manager)
        self.assertIn("initiateGovernmentChange(Town town, Resident initiator)", manager)
        self.assertIn("town.getMayor().getUUID().equals(initiator.getUUID())", manager)
        self.assertIn('args[0].equalsIgnoreCase("change")', command)
        self.assertIn('args[0].equalsIgnoreCase("vote")', command)
        self.assertIn('case "government-change"', listener)
        self.assertIn('case "government-vote-yes", "government-vote-no"', listener)
        self.assertIn('"government-change"', menu)

    def test_referendum_has_one_secret_vote_per_town_resident_and_strict_majority(self):
        manager = self.read("src/main/java/com/towny/politics/manager/PoliticsManager.java")
        self.assertIn("castGovernmentVote(Player voter, Town town, boolean change)", manager)
        self.assertIn("!town.hasResident(voter.getUniqueId())", manager)
        self.assertIn("hasVotedGovernment(town, voter.getUniqueId())", manager)
        self.assertIn("boolean approved = yes > no", manager)
        self.assertIn("finishGovernmentVote(town, false)", manager)
        self.assertIn("if (isGovernmentVoteActive(town))", manager)

    def test_admin_can_test_each_government_transition_outcome(self):
        command = self.read("src/main/java/com/towny/politics/command/PoliticsCommand.java")
        manager = self.read("src/main/java/com/towny/politics/manager/PoliticsManager.java")
        for operation in ("start", "end", "cancel", "ballot", "status"):
            self.assertIn('case "' + operation + '"', command)
        self.assertIn("adminStartGovernmentVote", command)
        self.assertIn("addTestGovernmentVote", command)
        self.assertIn("finishGovernmentVote(town, true)", command)
        self.assertIn("cancelGovernmentVote", manager)


if __name__ == "__main__":
    unittest.main()
