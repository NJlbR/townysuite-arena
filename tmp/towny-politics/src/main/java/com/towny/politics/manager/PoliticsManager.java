package com.towny.politics.manager;

import com.palmergames.bukkit.towny.TownyAPI;
import com.palmergames.bukkit.towny.object.Resident;
import com.palmergames.bukkit.towny.object.Town;
import com.towny.politics.TownyPoliticsPlugin;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.security.SecureRandom;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Town government and secret-ballot persistence. All mutations are server-thread only. */
public final class PoliticsManager {
    public enum Government { MONARCHY, REPUBLIC }

    private static final long DAY_MS = Duration.ofDays(1).toMillis();
    private static final long GOVERNMENT_VOTE_DURATION_MS = Duration.ofDays(3).toMillis();
    private final TownyPoliticsPlugin plugin;
    private final File file;
    private YamlConfiguration data;
    private final Map<UUID, Long> mayorChangeTokens = new HashMap<>();

    public PoliticsManager(TownyPoliticsPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "politics.yml");
    }

    public void load() {
        if (!plugin.getDataFolder().exists() && !plugin.getDataFolder().mkdirs()) {
            plugin.getLogger().severe("Не удалось создать папку данных TownyPolitics.");
        }
        data = YamlConfiguration.loadConfiguration(file);
    }

    public void initializeTowns(Collection<Town> towns) {
        long now = System.currentTimeMillis();
       for (Town town : towns) {
            String root = townPath(town);
            if (!data.contains(root + ".government")) data.set(root + ".government", Government.MONARCHY.name());
            if (isRepublic(town) && !data.contains(root + ".next-election")) {
                data.set(root + ".next-election", now + intervalMs());
            }
           for (Resident resident : town.getResidents()) ensureResidenceRecord(town, resident, now);
        }
        save();
    }

    public void shutdown() { save(); }

    public void tick() {
        long now = System.currentTimeMillis();
       for (Town town : towns()) {
            if (isGovernmentVoteActive(town)) {
                if (now >= governmentVoteEnd(town)) finishGovernmentVote(town, false);
                continue;
            }
            if (!isRepublic(town)) continue;
            String root = townPath(town);
            if (isElectionActive(town)) {
                if (now >= electionEnd(town)) finishElection(town, false);
            } else if (now >= data.getLong(root + ".next-election", now + intervalMs())) {
                startElection(town, false);
            }
        }
    }

    public List<Town> towns() {
        try {
            return new ArrayList<>(TownyAPI.getInstance().getTowns());
        } catch (Throwable error) {
            return new ArrayList<>();
        }
    }

    public Town findTown(String input) {
        if (input == null || input.isBlank()) return null;
        try {
            Town found = TownyAPI.getInstance().getTown(input);
            if (found != null) return found;
        } catch (Throwable ignored) { }
       for (Town town : towns()) {
            if (town.getName().equalsIgnoreCase(input) || town.getUUID().toString().equalsIgnoreCase(input)) return town;
        }
        return null;
    }

    public Resident findResident(String input) {
        if (input == null || input.isBlank()) return null;
        try { return TownyAPI.getInstance().getResident(input); }
        catch (Throwable ignored) { return null; }
    }

    private Resident findResidentById(UUID uuid) {
        try { return TownyAPI.getInstance().getResident(uuid); }
        catch (Throwable ignored) { return null; }
    }

    public Town getPlayerTown(Player player) {
        if (player == null) return null;
        try { return TownyAPI.getInstance().getTown(player); }
        catch (Throwable ignored) { return null; }
    }

    public Government government(Town town) {
        if (town == null) return Government.MONARCHY;
        String value = data.getString(townPath(town) + ".government", Government.MONARCHY.name());
        try { return Government.valueOf(value.toUpperCase()); }
        catch (IllegalArgumentException ignored) { return Government.MONARCHY; }
    }

    public boolean isRepublic(Town town) { return government(town) == Government.REPUBLIC; }

    public void setGovernment(Town town, Government government) {
        if (town == null || government == null) return;
        applyGovernment(town, government);
        save();
    }

    private void applyGovernment(Town town, Government government) {
        String root = townPath(town);
        data.set(root + ".government", government.name());
        data.set(root + ".election", null);
        data.set(root + ".government-vote.active", false);
        data.set(root + ".government-vote.voted", null);
        data.set(root + ".government-vote.yes", null);
        data.set(root + ".government-vote.no", null);
        if (government == Government.REPUBLIC) data.set(root + ".next-election", System.currentTimeMillis() + intervalMs());
        else data.set(root + ".next-election", null);
    }

    public long nextElection(Town town) { return data.getLong(townPath(town) + ".next-election", 0L); }
    public boolean isElectionActive(Town town) { return town != null && data.getBoolean(townPath(town) + ".election.active", false); }
    public long electionEnd(Town town) { return data.getLong(townPath(town) + ".election.ends-at", 0L); }
    public long electionStart(Town town) { return data.getLong(townPath(town) + ".election.started-at", 0L); }

    public boolean isGovernmentVoteActive(Town town) {
        return town != null && data.getBoolean(townPath(town) + ".government-vote.active", false);
    }

    public long governmentVoteEnd(Town town) { return data.getLong(townPath(town) + ".government-vote.ends-at", 0L); }
    public Government governmentVoteFrom(Town town) { return readGovernment(town, ".government-vote.from", government(town)); }
    public Government governmentVoteTo(Town town) { return readGovernment(town, ".government-vote.to", government(town)); }
    public boolean hasVotedGovernment(Town town, UUID residentId) {
        return town != null && residentId != null
                && data.getStringList(townPath(town) + ".government-vote.voted").contains(residentId.toString());
    }

    private Government readGovernment(Town town, String suffix, Government fallback) {
        if (town == null) return fallback;
        try { return Government.valueOf(data.getString(townPath(town) + suffix, fallback.name())); }
        catch (IllegalArgumentException ignored) { return fallback; }
    }

    /** Starts a three-day, secret referendum when the current mayor requests a change of government. */
    public boolean initiateGovernmentChange(Town town, Resident initiator) {
        if (town == null || initiator == null || town.getMayor() == null
                || !town.hasResident(initiator) || !town.getMayor().getUUID().equals(initiator.getUUID())) return false;
        return beginGovernmentVote(town);
    }

    /** Admin-only forced start for test scenarios. */
    public boolean adminStartGovernmentVote(Town town) {
        return beginGovernmentVote(town);
    }

    private boolean beginGovernmentVote(Town town) {
        if (town == null || town.getMayor() == null || isGovernmentVoteActive(town) || isElectionActive(town)) return false;
        Government from = government(town);
        Government to = from == Government.REPUBLIC ? Government.MONARCHY : Government.REPUBLIC;
        String root = townPath(town) + ".government-vote";
        long now = System.currentTimeMillis();
        data.set(root + ".active", true);
        data.set(root + ".started-at", now);
        data.set(root + ".ends-at", now + GOVERNMENT_VOTE_DURATION_MS);
        data.set(root + ".from", from.name());
        data.set(root + ".to", to.name());
        data.set(root + ".voted", new ArrayList<String>());
        data.set(root + ".yes", 0);
        data.set(root + ".no", 0);
        save();
        broadcast(town, "§6§lГолосование за смену строя открыто на 3 дня! §e" + from + " → " + to
                + "§6. Подайте тайный голос: /townypolitics vote yes или /townypolitics vote no.");
        return true;
    }

    /** Each current town resident may cast one anonymous yes/no vote. */
    public boolean castGovernmentVote(Player voter, Town town, boolean change) {
        if (voter == null || town == null || !isGovernmentVoteActive(town)) return false;
        if (System.currentTimeMillis() >= governmentVoteEnd(town)) {
            finishGovernmentVote(town, false);
            return false;
        }
        if (!town.hasResident(voter.getUniqueId()) || hasVotedGovernment(town, voter.getUniqueId())) return false;
        String root = townPath(town) + ".government-vote";
        List<String> voted = new ArrayList<>(data.getStringList(root + ".voted"));
        voted.add(voter.getUniqueId().toString());
        Collections.sort(voted);
        data.set(root + ".voted", voted);
        String countPath = root + (change ? ".yes" : ".no");
        data.set(countPath, data.getInt(countPath, 0) + 1);
        save();
        return true;
    }

    /** Adds an anonymous synthetic vote for administrator testing. */
    public boolean addTestGovernmentVote(Town town, boolean change) {
        if (town == null || !isGovernmentVoteActive(town)) return false;
        String path = townPath(town) + ".government-vote" + (change ? ".yes" : ".no");
        data.set(path, data.getInt(path, 0) + 1);
        save();
        return true;
    }

    /** Ends a referendum (automatically only after its deadline); strict majority is required to change government. */
    public boolean finishGovernmentVote(Town town, boolean forced) {
        if (town == null || !isGovernmentVoteActive(town)) return false;
        if (!forced && System.currentTimeMillis() < governmentVoteEnd(town)) return false;
        String root = townPath(town) + ".government-vote";
        int yes = data.getInt(root + ".yes", 0);
        int no = data.getInt(root + ".no", 0);
        Government from = readGovernment(town, ".government-vote.from", government(town));
        Government to = readGovernment(town, ".government-vote.to", from);
        boolean approved = yes > no;
        String last = root + ".last";
        data.set(last + ".started-at", data.getLong(root + ".started-at", 0L));
        data.set(last + ".finished-at", System.currentTimeMillis());
        data.set(last + ".from", from.name());
        data.set(last + ".to", to.name());
        data.set(last + ".yes", yes);
        data.set(last + ".no", no);
        data.set(last + ".approved", approved);
        data.set(root + ".active", false);
        data.set(root + ".voted", null);
        data.set(root + ".yes", null);
        data.set(root + ".no", null);
        if (approved && government(town) == from) applyGovernment(town, to);
        save();
        broadcast(town, "§6Голосование за смену строя завершено: §a" + yes + " за§7, §c" + no + " против§6.");
        if (approved && government(town) == to) broadcast(town, "§aБольшинство поддержало смену строя: теперь действует " + to + ". Действующий глава города сохраняет пост.");
        else if (yes == no) broadcast(town, "§eНичья: политический строй города не изменился.");
        else broadcast(town, "§eПредложение не набрало большинства; политический строй города не изменился.");
        return true;
    }

    public int lastGovernmentVoteYes(Town town) { return town == null ? 0 : data.getInt(townPath(town) + ".government-vote.last.yes", 0); }
    public int lastGovernmentVoteNo(Town town) { return town == null ? 0 : data.getInt(townPath(town) + ".government-vote.last.no", 0); }

    public void registerCreatedTown(Town town, Government government) {
        if (town == null) return;
        String root = townPath(town);
        data.set(root + ".government", (government == null ? Government.MONARCHY : government).name());
        data.set(root + ".created-at", System.currentTimeMillis());
        data.set(root + ".election.active", false);
        if (government == Government.REPUBLIC) data.set(root + ".next-election", System.currentTimeMillis() + intervalMs());
        else data.set(root + ".next-election", null);
        if (town.getMayor() != null) onResidentAdded(town, town.getMayor());
        save();
    }

    public boolean startElection(Town town, boolean forced) {
        if (town == null || !isRepublic(town) || isElectionActive(town) || isGovernmentVoteActive(town)) return false;
        long now = System.currentTimeMillis();
        String root = townPath(town) + ".election";
        data.set(root + ".active", true);
        data.set(root + ".started-at", now);
        data.set(root + ".ends-at", now + durationMs());
        data.set(root + ".voted", new ArrayList<String>());
        data.set(root + ".ballots", new ArrayList<String>());
        data.set(root + ".candidates", null);
        List<Resident> residents = new ArrayList<>(town.getResidents());
        residents.sort(Comparator.comparing(Resident::getName, String.CASE_INSENSITIVE_ORDER));
       for (Resident resident : residents) {
            if (!isEligibleCandidate(town, resident)) continue;
            String bio = presentation(town, resident.getUUID());
            if (bio.isBlank()) continue;
            String candidatePath = root + ".candidates." + resident.getUUID();
            data.set(candidatePath + ".name", resident.getName());
            data.set(candidatePath + ".presentation", bio);
        }
        data.set(townPath(town) + ".next-election", now + intervalMs());
        save();
        String notice = "§6В городе «" + town.getName() + "» открыты выборы мэра на "
                + plugin.getConfig().getInt("election-duration-days", 3) + " реальных дня. Голосование тайное.";
        broadcast(town, notice);
        return true;
    }

    public boolean finishElection(Town town, boolean forced) {
        if (town == null || !isElectionActive(town)) return false;
        String root = townPath(town) + ".election";
        List<String> ballots = data.getStringList(root + ".ballots");
        Map<String, Integer> counts = new LinkedHashMap<>();
        var candidateSection = data.getConfigurationSection(root + ".candidates");
        java.util.Set<String> candidateIds = candidateSection == null ? Collections.emptySet() : candidateSection.getKeys(false);
       for (String candidate : candidateIds) {
            counts.put(candidate, 0);
        }
       for (String ballot : ballots) if (counts.containsKey(ballot)) counts.put(ballot, counts.get(ballot) + 1);

        int top = -1;
        String winnerId = null;
        boolean tied = false;
       for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            if (entry.getValue() > top) {
                top = entry.getValue(); winnerId = entry.getKey(); tied = false;
            } else if (entry.getValue() == top) {
                tied = true;
            }
        }
        if (top <= 0) { winnerId = null; tied = false; }
        if (winnerId != null && !tied) {
            Resident winner = findResidentById(UUID.fromString(winnerId));
            if (winner == null || !town.hasResident(winner) || !changeMayor(town, winner)) winnerId = null;
        } else if (tied) winnerId = null;

        data.set(root + ".active", false);
        data.set(root + ".finished-at", System.currentTimeMillis());
        data.set(root + ".revealed-results", true);
        save();
        announceResults(town, counts, winnerId, tied, ballots.size());
        return true;
    }

    private void announceResults(Town town, Map<String, Integer> counts, String winnerId, boolean tied, int total) {
        broadcast(town, "§6§lВыборы мэра завершены §7(" + total + " голосов)");
        if (counts.isEmpty()) broadcast(town, "§eНет кандидатов с самопрезентациями; действующий мэр остаётся на посту.");
        else {
           for (Map.Entry<String, Integer> item : counts.entrySet()) {
                String name = data.getString(townPath(town) + ".election.candidates." + item.getKey() + ".name", item.getKey());
                broadcast(town, "§7 • §f" + name + "§7: §e" + item.getValue() + " голосов");
            }
            if (tied) broadcast(town, "§eНичья: действующий мэр остаётся на посту.");
            else if (winnerId != null) broadcast(town,
                    "§a" + data.getString(townPath(town) + ".election.candidates." + winnerId + ".name", winnerId) + " избран мэром до следующих выборов.");
            else broadcast(town, "§eНет действительных голосов; действующий мэр остаётся на посту.");
        }
    }

    public boolean castSecretBallot(Player voter, Town town, UUID candidateId) {
        if (voter == null || town == null || candidateId == null || !isElectionActive(town)) return false;
        if (!town.hasResident(voter.getUniqueId())) return false;
        String root = townPath(town) + ".election";
        String candidate = candidateId.toString();
        Resident nominee = findResidentById(candidateId);
        if (!data.contains(root + ".candidates." + candidate) || nominee == null || !town.hasResident(nominee)) return false;
        List<String> voted = new ArrayList<>(data.getStringList(root + ".voted"));
        if (voted.contains(voter.getUniqueId().toString())) return false;
        List<String> ballots = new ArrayList<>(data.getStringList(root + ".ballots"));
        ballots.add(candidate);
        voted.add(voter.getUniqueId().toString());
        // Keep voter eligibility and ballot ordering independent so the persisted vote order cannot identify voters.
        Collections.sort(voted);
        Collections.shuffle(ballots, new SecureRandom());
        data.set(root + ".ballots", ballots);
        data.set(root + ".voted", voted);
        save();
        return true;
    }

    public boolean hasVoted(Town town, UUID voter) {
        return town != null && data.getStringList(townPath(town) + ".election.voted").contains(voter.toString());
    }

    public List<Candidate> candidates(Town town) {
        List<Candidate> result = new ArrayList<>();
        if (town == null) return result;
        var section = data.getConfigurationSection(townPath(town) + ".election.candidates");
        if (section == null) return result;
       for (String id : section.getKeys(false)) {
            try {
                UUID uuid = UUID.fromString(id);
                result.add(new Candidate(uuid, data.getString(townPath(town) + ".election.candidates." + id + ".name", id),
                        data.getString(townPath(town) + ".election.candidates." + id + ".presentation", "")));
            } catch (IllegalArgumentException ignored) { }
        }
        result.sort(Comparator.comparing(c -> c.name, String.CASE_INSENSITIVE_ORDER));
        return result;
    }

    public List<Candidate> upcomingCandidates(Town town) {
        List<Candidate> result = new ArrayList<>();
        if (town == null) return result;
       for (Resident resident : town.getResidents()) {
            String bio = presentation(town, resident.getUUID());
            if (isEligibleCandidate(town, resident) && !bio.isBlank()) {
                result.add(new Candidate(resident.getUUID(), resident.getName(), bio));
            }
        }
        result.sort(Comparator.comparing(c -> c.name, String.CASE_INSENSITIVE_ORDER));
        return result;
    }

    public void addTestBallot(Town town, UUID candidate) {
        if (town == null || candidate == null || !isElectionActive(town)
                || !data.contains(townPath(town) + ".election.candidates." + candidate)) return;
        List<String> ballots = new ArrayList<>(data.getStringList(townPath(town) + ".election.ballots"));
        ballots.add(candidate.toString());
        Collections.shuffle(ballots, new SecureRandom());
        data.set(townPath(town) + ".election.ballots", ballots);
        save();
    }

    public void cancelGovernmentVote(Town town) {
        if (town == null || !isGovernmentVoteActive(town)) return;
        String root = townPath(town) + ".government-vote";
        data.set(root + ".active", false);
        data.set(root + ".voted", null);
        data.set(root + ".yes", null);
        data.set(root + ".no", null);
        save();
        broadcast(town, "§eГолосование за смену строя отменено администрацией. Строй города не изменён.");
    }

    public void cancelElection(Town town) {
        if (town == null) return;
        String election = townPath(town) + ".election";
        data.set(election + ".active", false);
        data.set(election + ".voted", null);
        data.set(election + ".ballots", null);
        data.set(election + ".candidates", null);
        data.set(townPath(town) + ".next-election", System.currentTimeMillis() + intervalMs());
        save();
    }

    public int eligibleCandidateCount(Town town) {
        int count = 0;
       for (Resident resident : town.getResidents()) if (isEligibleCandidate(town, resident) && !presentation(town, resident.getUUID()).isBlank()) count++;
        return count;
    }

    public boolean isEligibleCandidate(Town town, Resident resident) {
        return town != null && isRepublic(town) && resident != null && town.hasResident(resident)
                && System.currentTimeMillis() - residenceSince(town, resident) >= minimumResidenceMs();
    }

    public boolean setPresentation(Town town, Resident resident, String text) {
        if (!isEligibleCandidate(town, resident)) return false;
        String normalized = text == null ? "" : text.strip().replaceAll("[\\r\\n]+", " ");
        normalized = normalized.replaceAll("§.", "");
        int max = Math.max(80, plugin.getConfig().getInt("presentation-max-characters", 500));
        if (normalized.length() > max) normalized = normalized.substring(0, max);
        if (normalized.isBlank()) return false;
        data.set(townPath(town) + ".presentations." + resident.getUUID(), normalized);
        save();
        return true;
    }

    public String presentation(Town town, UUID residentId) {
        return town == null || residentId == null ? "" : data.getString(townPath(town) + ".presentations." + residentId, "");
    }

    public long residenceSince(Town town, Resident resident) {
        if (town == null || resident == null) return System.currentTimeMillis();
        String key = membershipPath(town, resident);
        if (!data.contains(key)) {
            long nativeTime = 0L;
            try { nativeTime = normalizeTimestamp(resident.getJoinedTownAt()); } catch (Throwable ignored) { }
            if (nativeTime <= 0L || nativeTime > System.currentTimeMillis()) nativeTime = System.currentTimeMillis();
            data.set(key, nativeTime);
        }
        return data.getLong(key, System.currentTimeMillis());
    }

    public void onResidentAdded(Town town, Resident resident) {
        if (town == null || resident == null) return;
        long nativeTime = 0L;
        try { nativeTime = normalizeTimestamp(resident.getJoinedTownAt()); } catch (Throwable ignored) { }
        if (nativeTime <= 0L || nativeTime > System.currentTimeMillis()) nativeTime = System.currentTimeMillis();
        data.set(membershipPath(town, resident), nativeTime);
        save();
    }

    public void onResidentRemoved(Town town, Resident resident) {
        if (town == null || resident == null) return;
        String id = resident.getUUID().toString();
        data.set(membershipPath(town, resident), null);
        data.set(townPath(town) + ".presentations." + id, null);
        save();
    }

    public void adminSetResidenceDays(Town town, Resident resident, int days) {
        if (town == null || resident == null) return;
        data.set(membershipPath(town, resident), System.currentTimeMillis() - Math.max(0, days) * DAY_MS);
        save();
    }

    public void adminSetPresentation(Town town, Resident resident, String text) {
        if (town == null || resident == null) return;
        String normalized = text == null ? "Test candidate presentation." : text.strip();
        int max = Math.max(80, plugin.getConfig().getInt("presentation-max-characters", 500));
        if (normalized.length() > max) normalized = normalized.substring(0, max);
        data.set(townPath(town) + ".presentations." + resident.getUUID(), normalized);
        save();
    }

    public boolean changeMayor(Town town, Resident resident) {
        if (town == null || resident == null || !town.hasResident(resident)) return false;
        mayorChangeTokens.put(town.getUUID(), System.currentTimeMillis() + 5_000L);
        try {
            town.setMayor(resident);
            town.save();
            return true;
        } catch (Throwable error) {
            plugin.getLogger().warning("Could not set mayor of " + town.getName() + ": " + error.getMessage());
            return false;
        } finally {
            mayorChangeTokens.remove(town.getUUID());
        }
    }

    public boolean mayChangeMayor(Town town) {
        return town == null || !isRepublic(town) || mayorChangeTokens.getOrDefault(town.getUUID(), 0L) >= System.currentTimeMillis();
    }

    public void resetTown(Town town) {
        if (town == null) return;
        data.set("towns." + town.getUUID(), null);
        data.set(townPath(town) + ".government", Government.MONARCHY.name());
        save();
    }

    public void deleteTown(Town town) {
        if (town != null) deleteTownById(town.getUUID());
    }

    public void deleteTownById(UUID townId) {
        if (townId != null) data.set("towns." + townId, null);
        save();
    }

    private void broadcast(Town town, String message) {
        if (town == null) return;
       for (Resident resident : town.getResidents()) {
            Player online = Bukkit.getPlayer(resident.getUUID());
            if (online != null) online.sendMessage(message);
        }
    }

    public String townPath(Town town) { return "towns." + town.getUUID(); }

    private String membershipPath(Town town, Resident resident) {
        return townPath(town) + ".residence." + resident.getUUID();
    }

    private void ensureResidenceRecord(Town town, Resident resident, long now) {
        if (data.contains(membershipPath(town, resident))) return;
        long timestamp = 0L;
        try { timestamp = normalizeTimestamp(resident.getJoinedTownAt()); } catch (Throwable ignored) { }
        if (timestamp <= 0L || timestamp > now) timestamp = now;
        data.set(membershipPath(town, resident), timestamp);
    }

    private long normalizeTimestamp(long timestamp) {
        if (timestamp > 0L && timestamp < 100_000_000_000L) return timestamp * 1000L;
        return timestamp;
    }

    private long intervalMs() { return Math.max(1, plugin.getConfig().getInt("election-interval-days", 14)) * DAY_MS; }
    private long durationMs() { return Math.max(1, plugin.getConfig().getInt("election-duration-days", 3)) * DAY_MS; }
    private long minimumResidenceMs() { return Math.max(0, plugin.getConfig().getInt("minimum-residence-days-to-run", 14)) * DAY_MS; }

    public void save() {
        if (data == null) return;
        try { data.save(file); }
        catch (IOException error) { plugin.getLogger().severe("Не удалось сохранить данные TownyPolitics: " + error.getMessage()); }
    }

    public static final class Candidate {
        public final UUID uuid;
        public final String name;
        public final String presentation;
        public Candidate(UUID uuid, String name, String presentation) {
            this.uuid = uuid; this.name = name; this.presentation = presentation;
        }
    }
}
