package pl.biedronka;

import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Chest;
import org.bukkit.block.data.Ageable;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.command.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.*;
import org.bukkit.scoreboard.*;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.util.*;

/**
 * Biedronka v2 - sklep, rangi, admin panel, prace, struktury, hacker client.
 * Plugin pod Paper 1.21.x (gracze nie potrzebuja zadnych modow).
 */
@SuppressWarnings("deprecation")
public class BiedronkaPlugin extends JavaPlugin implements Listener {

    static final String CUR = "$";
    static final String[] CHEATS = {"fly", "speed", "killaura", "nofall", "fullbright", "highjump", "scaffold"};
    static final String[] CHEAT_NAMES = {"Fly", "Speed", "KillAura", "NoFall", "FullBright", "HighJump", "Scaffold"};
    static final String[] DEATHS = {
            "%s zobaczyl cene bez promocji i padl",
            "%s zostal zjedzony przez kolejke do kasy nr 1",
            "%s nie mial karty Moja Biedronka i nie przezyl",
            "%s poslizgnal sie na skorce od banana",
            "%s dostal paragon grozy i zszedl na zawal",
            "%s probowal wyniesc wozek ze sklepu"
    };
    static final String[] JOKES = {
            "Jest pusta. Tak jak twoje konto.",
            "Przeczytales to? Gratulacje, to tyle.",
            "Ten przedmiot nie robi nic. I robi to swietnie.",
            "Kasjerka mowi: 'Prosze nie dotykac'.",
            "Zaraz wracam. (nie wroce)",
            "Sigma nie uzywa kijow od szczotki. A jednak trzymasz."
    };

    final Random rnd = new Random();
    File dataFile;
    YamlConfiguration data;
    NamespacedKey ID, ROLE;
    final List<Offer> offers = new ArrayList<>();
    final Map<String, ItemStack> protos = new HashMap<>();
    final Map<UUID, Set<String>> cheats = new HashMap<>();
    final Map<UUID, UUID> awaitingNick = new HashMap<>();
    final Map<UUID, Long> blessCd = new HashMap<>();
    final Set<UUID> vanished = new HashSet<>();
    long promoUntil = 0;
    int tick = 0;

    // ====================================================== RANGI

    enum Rank {
        OP("OP", ChatColor.RED, Material.RED_WOOL),
        TECHNIK("Technik", ChatColor.AQUA, Material.CYAN_WOOL),
        SIGMA("Gracz Sigma", ChatColor.LIGHT_PURPLE, Material.MAGENTA_WOOL),
        GRACZ("Gracz", ChatColor.GRAY, Material.LIGHT_GRAY_WOOL),
        HACKER("Hacker", ChatColor.GREEN, Material.LIME_WOOL);

        final String label;
        final ChatColor color;
        final Material icon;

        Rank(String l, ChatColor c, Material m) {
            label = l;
            color = c;
            icon = m;
        }

        static Rank parse(String s) {
            if (s == null) return null;
            switch (s.toLowerCase()) {
                case "op": return OP;
                case "technik": return TECHNIK;
                case "sigma": case "graczsigma": case "gracz_sigma": return SIGMA;
                case "gracz": return GRACZ;
                case "hacker": return HACKER;
                default: return null;
            }
        }
    }

    record Offer(ItemStack stack, int price) {}

    static class Menu implements InventoryHolder {
        final String type;
        final UUID target;
        final Inventory inv;
        final List<UUID> ids = new ArrayList<>();

        Menu(String type, UUID target, int size, String title) {
            this.type = type;
            this.target = target;
            this.inv = Bukkit.createInventory(this, size, title);
        }

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    // ====================================================== START / STOP

    @Override
    public void onEnable() {
        ID = new NamespacedKey(this, "id");
        ROLE = new NamespacedKey(this, "role");
        getDataFolder().mkdirs();
        dataFile = new File(getDataFolder(), "data.yml");
        data = YamlConfiguration.loadConfiguration(dataFile);
        buildOffers();
        getServer().getPluginManager().registerEvents(this, this);
        Bukkit.getScheduler().runTaskTimer(this, this::tickHackers, 20L, 5L);
        Bukkit.getScheduler().runTaskTimer(this, this::promo, 12000L, 12000L);
        Bukkit.getScheduler().runTaskTimer(this, this::eggs, 600L, 600L);
        Bukkit.getScheduler().runTaskTimer(this, this::save, 1200L, 1200L);
        Bukkit.getScheduler().runTask(this, this::buildSpawn);
        getLogger().info("Biedronka v2 wlaczona. Zapraszamy na zakupy!");
    }

    @Override
    public void onDisable() {
        save();
        for (Player p : Bukkit.getOnlinePlayers()) disableAll(p);
    }

    void save() {
        try {
            data.save(dataFile);
        } catch (IOException ex) {
            getLogger().warning("Nie mozna zapisac data.yml: " + ex.getMessage());
        }
    }

    String c(String s) {
        return ChatColor.translateAlternateColorCodes('&', s);
    }

    // ====================================================== DANE GRACZA

    Rank rank(UUID id) {
        Rank r = Rank.parse(data.getString("p." + id + ".rank"));
        return r == null ? Rank.GRACZ : r;
    }

    boolean isStaff(CommandSender s) {
        if (!(s instanceof Player p)) return true;
        Rank r = rank(p.getUniqueId());
        return r == Rank.OP || r == Rank.TECHNIK;
    }

    boolean isOpRank(CommandSender s) {
        if (!(s instanceof Player p)) return true;
        return rank(p.getUniqueId()) == Rank.OP;
    }

    boolean hackAccess(Player p) {
        Rank r = rank(p.getUniqueId());
        return r == Rank.HACKER || r == Rank.OP || r == Rank.TECHNIK;
    }

    int money(UUID id) {
        return data.getInt("p." + id + ".money", 0);
    }

    void setMoney(UUID id, int v) {
        data.set("p." + id + ".money", Math.max(0, v));
    }

    void bar(Player p, String msg) {
        p.sendActionBar(net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacySection().deserialize(c(msg)));
    }

    void pay(Player p, int amt, String why) {
        setMoney(p.getUniqueId(), money(p.getUniqueId()) + amt);
        bar(p, "&a+" + amt + CUR + " &7" + why);
    }

    void give(Player p, ItemStack s) {
        for (ItemStack left : p.getInventory().addItem(s).values())
            p.getWorld().dropItem(p.getLocation(), left);
    }

    void setRank(OfflinePlayer t, Rank r) {
        data.set("p." + t.getUniqueId() + ".rank", r.name().toLowerCase());
        save();
        Player o = t.getPlayer();
        if (o != null) {
            applyRank(o);
            o.sendMessage(c("&eTwoja ranga to teraz: ") + r.color + r.label);
        }
    }

    void setNick(OfflinePlayer t, String nick) {
        data.set("p." + t.getUniqueId() + ".nick", nick == null ? null : c(nick));
        save();
        if (t.getPlayer() != null) applyRank(t.getPlayer());
    }

    void applyRank(Player p) {
        UUID id = p.getUniqueId();
        String k = "p." + id;
        Rank r = rank(id);
        boolean hide = data.getBoolean(k + ".hidetag");
        String nick = data.getString(k + ".nick", p.getName());
        String tag = hide ? "" : r.color + "[" + r.label + "] ";
        p.setDisplayName(r.color + nick + ChatColor.RESET);
        p.setPlayerListName(tag + r.color + nick);

        Scoreboard sb = Bukkit.getScoreboardManager().getMainScoreboard();
        for (Team t : sb.getTeams())
            if (t.getName().startsWith("bd_")) t.removeEntry(p.getName());
        String tn = "bd_" + (hide ? "h_" : "") + r.name();
        Team team = sb.getTeam(tn);
        if (team == null) team = sb.registerNewTeam(tn);
        team.setPrefix(tag);
        team.setColor(r.color);
        team.addEntry(p.getName());

        boolean shouldOp = r == Rank.OP || r == Rank.TECHNIK;
        if (p.isOp() != shouldOp) p.setOp(shouldOp);
        if (!hackAccess(p)) disableAll(p);

        if (r == Rank.SIGMA && !data.getBoolean(k + ".card")) {
            data.set(k + ".card", true);
            give(p, protos.get("karta").clone());
            p.sendMessage(c("&cDostales karte &lMoja Biedronka&c! Zniżki czekaja."));
        }
    }

    boolean hasCard(Player p) {
        for (ItemStack s : p.getInventory().getContents())
            if ("karta".equals(idOf(s))) return true;
        return false;
    }

    int price(Player p, int base) {
        double m = 1;
        if (hasCard(p)) m *= 0.85;
        if (System.currentTimeMillis() < promoUntil) m *= 0.75;
        return Math.max(1, (int) Math.round(base * m));
    }

    String idOf(ItemStack s) {
        if (s == null || !s.hasItemMeta()) return null;
        return s.getItemMeta().getPersistentDataContainer().get(ID, PersistentDataType.STRING);
    }

    // ====================================================== ITEMY I SKLEP

    ItemStack reg(String id, Material m, String name, int price, String... lore) {
        ItemStack s = new ItemStack(m);
        ItemMeta im = s.getItemMeta();
        im.setDisplayName(c(name));
        List<String> l = new ArrayList<>();
        for (String x : lore) l.add(c(x));
        im.setLore(l);
        im.getPersistentDataContainer().set(ID, PersistentDataType.STRING, id);
        s.setItemMeta(im);
        protos.put(id, s);
        if (price > 0) offers.add(new Offer(s, price));
        return s;
    }

    void norm(Material m, int amt, int price) {
        offers.add(new Offer(new ItemStack(m, amt), price));
    }

    void buildOffers() {
        // zwykle, potrzebne rzeczy
        norm(Material.BREAD, 16, 8);
        norm(Material.COOKED_BEEF, 16, 20);
        norm(Material.TORCH, 64, 10);
        norm(Material.COAL, 32, 12);
        norm(Material.IRON_PICKAXE, 1, 25);
        norm(Material.SHIELD, 1, 20);
        norm(Material.ARROW, 32, 12);
        norm(Material.GOLDEN_APPLE, 1, 40);
        norm(Material.ENDER_PEARL, 2, 30);
        norm(Material.OAK_LOG, 32, 16);
        norm(Material.RED_BED, 1, 15);
        norm(Material.WATER_BUCKET, 1, 8);
        norm(Material.COBBLESTONE, 64, 6);
        norm(Material.DIAMOND, 1, 60);
        // dziwne, smieszne i uzyteczne
        reg("karta", Material.NAME_TAG, "&c&lMoja Biedronka", 60,
                "&7Karta lojalnosciowa", "&aZnizka -15% w sklepie", "&8Wystarczy miec w ekwipunku");
        reg("bulka", Material.BREAD, "&6Bulka Sigmy", 25,
                "&7Prawy klik: Sila II (30s) + leczenie");
        reg("ogorek", Material.SEA_PICKLE, "&aOgorek Kiszony Mocy", 30,
                "&7Prawy klik: Skok III (60s)");
        reg("reklamowka", Material.ENDER_CHEST, "&fReklamowka Bez Dna", 150,
                "&7Prawy klik: otwiera twoj enderchest");
        reg("wozek", Material.MINECART, "&7Wozek Sklepowy Turbo", 80,
                "&7Prawy klik: Szybkosc III (20s)", "&8Cooldown 30s");
        reg("kapusta", Material.FIRE_CHARGE, "&2Kapusta Zaglady", 45,
                "&7Prawy klik: bum (bez niszczenia blokow)");
        reg("magnes", Material.LODESTONE, "&bMagnes z Lodowki", 90,
                "&7Prawy klik: przyciaga itemy w promieniu 12 blokow");
        reg("kurczak", Material.COOKED_CHICKEN, "&eKurczak z Rozna Hot", 35,
                "&7Prawy klik: pelne zdrowie i jedzenie");
        reg("zwrot", Material.COMPASS, "&dZwrot Towaru", 60,
                "&7Prawy klik: teleport do lozka / spawnu", "&8Cooldown 60s");
        reg("energetyk", Material.HONEY_BOTTLE, "&5Energetyk Sigma Boost", 55,
                "&7Prawy klik: Szybkosc II + Haste II (60s)");
        reg("lornetka", Material.SPYGLASS, "&9Lornetka Janusza", 40,
                "&7Prawy klik: widzenie w nocy (5 min)");
        reg("papier", Material.PAPER, "&fRolka Papieru Premium", 35,
                "&7Prawy klik: dash do przodu", "&8Cooldown 2s");
        reg("banan", Material.GOLDEN_CARROT, "&eBanan z Biedronki", 20,
                "&7Prawy klik: spadanie jak piorko (60s)");
        reg("siekiera", Material.DIAMOND_AXE, "&6&lSiekiera Drwala Janusza", 200,
                "&7Sciaga cale drzewo jednym ciosem");
        reg("xp", Material.EXPERIENCE_BOTTLE, "&aButelka Madrosci Janusza", 70,
                "&7Prawy klik: +5 poziomow");
        reg("paragon", Material.PAPER, "&cLos z Paragonu", 15,
                "&7Prawy klik: losowa nagroda (albo nic)");
        reg("gluptas", Material.STICK, "&8Kij od Szczotki Hali", 3,
                "&7Zupelnie bez sensu. Prawy klik: zobacz co sie stanie");
        reg("jajko", Material.GOLD_NUGGET, "&6Zlote Jajko", 0,
                "&7Prawy klik: +10" + CUR);
    }

    void openShop(Player p) {
        Menu m = new Menu("shop", null, 54, c("&c&lBiedronka v2"));
        for (int i = 0; i < offers.size() && i < 45; i++) {
            Offer o = offers.get(i);
            ItemStack s = o.stack().clone();
            ItemMeta im = s.getItemMeta();
            List<String> l = im.hasLore() ? new ArrayList<>(im.getLore()) : new ArrayList<>();
            l.add("");
            l.add(c("&7Cena: &e" + price(p, o.price()) + CUR + (price(p, o.price()) < o.price() ? " &a(znizka!)" : "")));
            im.setLore(l);
            s.setItemMeta(im);
            m.inv.setItem(i, s);
        }
        m.inv.setItem(49, balanceItem(p));
        p.openInventory(m.inv);
    }

    ItemStack balanceItem(Player p) {
        return icon(Material.GOLD_INGOT, "&eTwoje saldo: &a" + money(p.getUniqueId()) + CUR,
                hasCard(p) ? "&aKarta Moja Biedronka: -15%" : "&7Brak karty Moja Biedronka",
                System.currentTimeMillis() < promoUntil ? "&cPROMOCJA -25% aktywna!" : "&8Promocja co 10 minut");
    }

    ItemStack icon(Material m, String name, String... lore) {
        ItemStack s = new ItemStack(m);
        ItemMeta im = s.getItemMeta();
        im.setDisplayName(c(name));
        List<String> l = new ArrayList<>();
        for (String x : lore) l.add(c(x));
        im.setLore(l);
        s.setItemMeta(im);
        return s;
    }

    // ====================================================== ADMIN PANEL

    void openPanel(Player p) {
        Menu m = new Menu("panel", null, 54, c("&4&lAdmin Panel"));
        int i = 0;
        for (Player t : Bukkit.getOnlinePlayers()) {
            if (i >= 45) break;
            ItemStack h = new ItemStack(Material.PLAYER_HEAD);
            SkullMeta sm = (SkullMeta) h.getItemMeta();
            sm.setOwningPlayer(t);
            sm.setDisplayName(c("&f" + t.getName()));
            Rank r = rank(t.getUniqueId());
            sm.setLore(Arrays.asList(c("&7Ranga: ") + r.color + r.label,
                    c("&7Kasa: &e" + money(t.getUniqueId()) + CUR), c("&8Kliknij aby zarzadzac")));
            h.setItemMeta(sm);
            m.inv.setItem(i, h);
            m.ids.add(t.getUniqueId());
            i++;
        }
        p.openInventory(m.inv);
    }

    void openPlayerMenu(Player admin, UUID target) {
        OfflinePlayer t = Bukkit.getOfflinePlayer(target);
        String k = "p." + target;
        Menu m = new Menu("pm", target, 27, c("&4Gracz: &f" + t.getName()));
        Rank[] rs = Rank.values();
        for (int i = 0; i < rs.length; i++)
            m.inv.setItem(i, icon(rs[i].icon, rs[i].color + "Ustaw range: " + rs[i].label,
                    rank(target) == rs[i] ? "&aAktualna ranga" : "&7Kliknij aby nadac"));
        boolean hide = data.getBoolean(k + ".hidetag");
        m.inv.setItem(9, icon(Material.NAME_TAG, "&eTag rangi: " + (hide ? "&cUKRYTY" : "&aWIDOCZNY"), "&7Kliknij aby przelaczyc"));
        m.inv.setItem(10, icon(Material.ANVIL, "&eZmien nick", "&7Wpiszesz go na czacie"));
        m.inv.setItem(11, icon(Material.GOLDEN_APPLE, "&aWylecz i nakarm"));
        m.inv.setItem(12, icon(Material.GRASS_BLOCK, "&bPrzelacz tryb gry (survival/creative)"));
        m.inv.setItem(13, icon(Material.BARRIER, "&cKick"));
        m.inv.setItem(14, icon(Material.TNT, "&4BAN"));
        m.inv.setItem(15, icon(Material.BOOK, "&eMute: " + (data.getBoolean(k + ".muted") ? "&cTAK" : "&aNIE"), "&7Kliknij aby przelaczyc"));
        m.inv.setItem(16, icon(Material.GOLD_INGOT, "&a+100" + CUR));
        m.inv.setItem(17, icon(Material.IRON_INGOT, "&c-100" + CUR));
        m.inv.setItem(18, icon(Material.ENDER_PEARL, "&dTeleport do gracza"));
        m.inv.setItem(19, icon(Material.ENDER_EYE, "&dPrzenies gracza do siebie"));
        m.inv.setItem(20, icon(Material.WITHER_SKELETON_SKULL, "&4Zabij"));
        m.inv.setItem(22, icon(Material.ARROW, "&7Powrot"));
        admin.openInventory(m.inv);
    }

    // ====================================================== HACKER CLIENT

    void openHack(Player p) {
        Menu m = new Menu("hack", null, 18, c("&a&lHacker Client"));
        Set<String> s = cheats.getOrDefault(p.getUniqueId(), Collections.emptySet());
        for (int i = 0; i < CHEATS.length; i++) {
            boolean on = s.contains(CHEATS[i]);
            m.inv.setItem(i, icon(on ? Material.LIME_DYE : Material.GRAY_DYE,
                    (on ? "&a" : "&7") + CHEAT_NAMES[i] + (on ? " &2[ON]" : " &8[OFF]")));
        }
        m.inv.setItem(17, icon(Material.BARRIER, "&cWylacz wszystko"));
        p.openInventory(m.inv);
    }

    void setCheat(Player p, String name, boolean on) {
        Set<String> s = cheats.computeIfAbsent(p.getUniqueId(), k -> new HashSet<>());
        if (on) s.add(name); else s.remove(name);
        switch (name) {
            case "fly":
                if (on) p.setAllowFlight(true);
                else if (p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE) {
                    p.setFlying(false);
                    p.setAllowFlight(false);
                }
                break;
            case "speed":
                p.setWalkSpeed(on ? 0.45f : 0.2f);
                p.setFlySpeed(on ? 0.25f : 0.1f);
                break;
            case "fullbright":
                if (on) p.addPotionEffect(new PotionEffect(PotionEffectType.NIGHT_VISION, PotionEffect.INFINITE_DURATION, 0, false, false));
                else p.removePotionEffect(PotionEffectType.NIGHT_VISION);
                break;
            case "highjump":
                if (on) p.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, PotionEffect.INFINITE_DURATION, 2, false, false));
                else p.removePotionEffect(PotionEffectType.JUMP_BOOST);
                break;
            default:
                break;
        }
    }

    void disableAll(Player p) {
        Set<String> s = cheats.get(p.getUniqueId());
        if (s == null) return;
        for (String x : new ArrayList<>(s)) setCheat(p, x, false);
        cheats.remove(p.getUniqueId());
    }

    void tickHackers() {
        tick++;
        for (Player p : Bukkit.getOnlinePlayers()) {
            Set<String> s = cheats.get(p.getUniqueId());
            if (s == null || s.isEmpty()) continue;
            if (s.contains("killaura") && tick % 2 == 0) {
                for (Entity e : p.getNearbyEntities(4.5, 3, 4.5)) {
                    if (e instanceof Enemy && e instanceof LivingEntity le) {
                        le.damage(6, p);
                        p.swingMainHand();
                        p.getWorld().spawnParticle(Particle.CRIT, le.getLocation().add(0, 1, 0), 8);
                    }
                }
            }
            if (s.contains("scaffold")) {
                Block under = p.getLocation().clone().subtract(0, 1, 0).getBlock();
                Material h = p.getInventory().getItemInMainHand().getType();
                if (under.getType().isAir() && h.isBlock() && h.isSolid() && !p.isFlying())
                    under.setType(h);
            }
        }
    }

    // ====================================================== RANDOMY

    void promo() {
        promoUntil = System.currentTimeMillis() + 120000;
        Bukkit.broadcastMessage(c("&c&l[BIEDRONKA] &ePROMOCJA BLYSKAWICZNA! -25% na wszystko przez 2 minuty! &7/sklep"));
    }

    void eggs() {
        for (World w : Bukkit.getWorlds())
            for (Chicken ch : w.getEntitiesByClass(Chicken.class))
                if (rnd.nextInt(100) < 4) {
                    w.dropItemNaturally(ch.getLocation(), protos.get("jajko").clone());
                    w.playSound(ch.getLocation(), Sound.ENTITY_CHICKEN_EGG, 1f, 0.5f);
                }
    }

    void reward(Player p) {
        switch (rnd.nextInt(7)) {
            case 0: pay(p, 25, "z paragonu"); break;
            case 1: give(p, new ItemStack(Material.DIAMOND, 2)); p.sendMessage(c("&bWygrales 2 diamenty!")); break;
            case 2: give(p, new ItemStack(Material.GOLDEN_APPLE)); p.sendMessage(c("&6Zlote jablko!")); break;
            case 3: give(p, protos.get("ogorek").clone()); p.sendMessage(c("&aOgorek Kiszony Mocy!")); break;
            case 4: pay(p, 100, "JACKPOT z paragonu!"); break;
            case 5: p.giveExpLevels(3); p.sendMessage(c("&a+3 poziomy")); break;
            default: p.sendMessage(c("&7Paragon byl uniewazniony. Nic nie dostajesz.")); break;
        }
    }

    void randomFind(Player p) {
        switch (rnd.nextInt(6)) {
            case 0: pay(p, 5, "znalazles 5" + CUR + " w ziemi!"); break;
            case 1: give(p, protos.get("paragon").clone()); p.sendMessage(c("&eWykopales zgubiony paragon!")); break;
            case 2: give(p, new ItemStack(Material.DIAMOND)); p.sendMessage(c("&bDiament! Ktos to tu zgubil.")); break;
            case 3: give(p, protos.get("ogorek").clone()); p.sendMessage(c("&aWykopales ogorka. Nikt nie wie jak.")); break;
            case 4: p.giveExpLevels(1); p.sendMessage(c("&aStary rachunek za prad... +1 poziom")); break;
            default: pay(p, 20, "zgubiony portfel Janusza!"); break;
        }
    }

    // ====================================================== STRUKTURY

    void set(World w, int x, int y, int z, Material m) {
        w.getBlockAt(x, y, z).setType(m, false);
    }

    void fill(World w, int x1, int y1, int z1, int x2, int y2, int z2, Material m) {
        for (int x = Math.min(x1, x2); x <= Math.max(x1, x2); x++)
            for (int y = Math.min(y1, y2); y <= Math.max(y1, y2); y++)
                for (int z = Math.min(z1, z2); z <= Math.max(z1, z2); z++)
                    set(w, x, y, z, m);
    }

    Villager npc(World w, double x, double y, double z, String name, String role, Villager.Profession pr) {
        return w.spawn(new Location(w, x, y, z), Villager.class, v -> {
            v.setAI(false);
            v.setInvulnerable(true);
            v.setPersistent(true);
            v.setSilent(true);
            v.setCustomName(c(name));
            v.setCustomNameVisible(true);
            v.setProfession(pr);
            v.getPersistentDataContainer().set(ROLE, PersistentDataType.STRING, role);
        });
    }

    void label(World w, double x, double y, double z, String text) {
        w.spawn(new Location(w, x, y, z), ArmorStand.class, a -> {
            a.setVisible(false);
            a.setGravity(false);
            a.setMarker(true);
            a.setInvulnerable(true);
            a.setCustomName(c(text));
            a.setCustomNameVisible(true);
        });
    }

    /** cy = pierwszy wolny blok nad ziemia */
    void build(String name, World w, int cx, int cy, int cz) {
        switch (name) {
            case "pomnik": {
                fill(w, cx - 2, cy, cz - 2, cx + 2, cy + 9, cz + 2, Material.AIR);
                fill(w, cx - 2, cy - 4, cz - 2, cx + 2, cy - 1, cz + 2, Material.STONE_BRICKS);
                fill(w, cx - 2, cy, cz - 2, cx + 2, cy, cz + 2, Material.STONE_BRICKS);
                fill(w, cx - 1, cy + 1, cz - 1, cx + 1, cy + 1, cz + 1, Material.POLISHED_ANDESITE);
                fill(w, cx, cy + 2, cz, cx, cy + 3, cz, Material.QUARTZ_PILLAR);
                set(w, cx, cy + 4, cz, Material.GOLD_BLOCK);
                for (int dx = -2; dx <= 2; dx += 4)
                    for (int dz = -2; dz <= 2; dz += 4)
                        set(w, cx + dx, cy + 1, cz + dz, Material.LANTERN);
                for (int dx = -1; dx <= 1; dx++)
                    for (int dz = -1; dz <= 1; dz++)
                        if (dx != 0 || dz != 0) set(w, cx + dx, cy + 8, cz + dz, Material.GLOWSTONE);
                npc(w, cx + 0.5, cy + 5, cz + 0.5, "&6&lSwiety Villager", "pomnik", Villager.Profession.CLERIC);
                label(w, cx + 0.5, cy + 9.2, cz + 0.5, "&e&lPOMNIK SWIETEGO VILLAGERA");
                break;
            }
            case "biedronka": {
                fill(w, cx - 4, cy, cz - 4, cx + 4, cy + 7, cz + 4, Material.AIR);
                fill(w, cx - 4, cy - 4, cz - 4, cx + 4, cy - 1, cz + 4, Material.STONE_BRICKS);
                fill(w, cx - 4, cy - 1, cz - 4, cx + 4, cy - 1, cz + 4, Material.SMOOTH_STONE);
                fill(w, cx - 4, cy, cz - 4, cx + 4, cy + 2, cz + 4, Material.RED_CONCRETE);
                fill(w, cx - 4, cy + 3, cz - 4, cx + 4, cy + 3, cz + 4, Material.YELLOW_CONCRETE);
                fill(w, cx - 3, cy, cz - 3, cx + 3, cy + 3, cz + 3, Material.AIR);
                fill(w, cx - 4, cy + 4, cz - 4, cx + 4, cy + 4, cz + 4, Material.BLACK_CONCRETE);
                fill(w, cx, cy, cz + 4, cx, cy + 1, cz + 4, Material.AIR);
                for (int x : new int[]{-3, -2, 2, 3}) set(w, cx + x, cy + 1, cz + 4, Material.GLASS_PANE);
                set(w, cx - 4, cy + 1, cz, Material.GLASS_PANE);
                set(w, cx + 4, cy + 1, cz, Material.GLASS_PANE);
                for (int sx = -2; sx <= 2; sx += 4)
                    for (int sz = -2; sz <= 2; sz += 4)
                        set(w, cx + sx, cy + 3, cz + sz, Material.SEA_LANTERN);
                for (int x = -3; x <= 3; x++) {
                    set(w, cx + x, cy, cz - 3, Material.BARREL);
                    if (x % 2 == 0) set(w, cx + x, cy + 1, cz - 3, Material.CAKE);
                }
                fill(w, cx + 1, cy, cz + 1, cx + 3, cy, cz + 1, Material.SMOOTH_QUARTZ);
                set(w, cx + 3, cy + 1, cz + 1, Material.LECTERN);
                npc(w, cx + 2.5, cy, cz + 0.5, "&c&lKasjerka Halina", "kasjer", Villager.Profession.NITWIT);
                label(w, cx + 0.5, cy + 5, cz + 4.5, "&c&lBIEDRONKA v2");
                break;
            }
            case "wieza": {
                fill(w, cx - 2, cy, cz - 2, cx + 2, cy + 14, cz + 2, Material.AIR);
                fill(w, cx - 2, cy - 4, cz - 2, cx + 2, cy - 1, cz + 2, Material.BLACKSTONE);
                fill(w, cx - 2, cy, cz - 2, cx + 2, cy + 11, cz + 2, Material.POLISHED_BLACKSTONE_BRICKS);
                fill(w, cx - 1, cy, cz - 1, cx + 1, cy + 10, cz + 1, Material.AIR);
                fill(w, cx, cy, cz + 2, cx, cy + 1, cz + 2, Material.AIR);
                set(w, cx, cy + 11, cz - 1, Material.AIR);
                BlockData ld = Material.LADDER.createBlockData();
                ((Directional) ld).setFacing(BlockFace.SOUTH);
                for (int y = cy; y <= cy + 11; y++) w.getBlockAt(cx, y, cz - 1).setBlockData(ld, false);
                set(w, cx + 1, cy + 3, cz + 1, Material.SEA_LANTERN);
                set(w, cx + 1, cy + 7, cz + 1, Material.SEA_LANTERN);
                for (int dx = -2; dx <= 2; dx += 4)
                    for (int dz = -2; dz <= 2; dz += 4)
                        set(w, cx + dx, cy + 12, cz + dz, Material.GOLD_BLOCK);
                Block cb = w.getBlockAt(cx + 1, cy + 12, cz + 1);
                cb.setType(Material.CHEST, false);
                Chest ch = (Chest) cb.getState();
                ch.getBlockInventory().addItem(protos.get("karta").clone(), protos.get("paragon").clone(),
                        protos.get("paragon").clone(), protos.get("energetyk").clone(), new ItemStack(Material.DIAMOND, 3));
                label(w, cx + 0.5, cy + 13.5, cz + 0.5, "&5&lWIEZA SIGMY");
                break;
            }
            default:
                break;
        }
    }

    void buildSpawn() {
        if (data.getBoolean("spawn_built")) return;
        World w = Bukkit.getWorlds().get(0);
        Location s = w.getSpawnLocation();
        int bx = s.getBlockX() + 10, bz = s.getBlockZ();
        build("biedronka", w, bx, w.getHighestBlockYAt(bx, bz, HeightMap.MOTION_BLOCKING_NO_LEAVES) + 1, bz);
        int px = s.getBlockX() - 10;
        build("pomnik", w, px, w.getHighestBlockYAt(px, bz, HeightMap.MOTION_BLOCKING_NO_LEAVES) + 1, bz);
        data.set("spawn_built", true);
        save();
    }

    @EventHandler
    public void onChunk(ChunkLoadEvent e) {
        if (!e.isNewChunk()) return;
        World w = e.getWorld();
        if (w.getEnvironment() != World.Environment.NORMAL) return;
        if (rnd.nextInt(1000) >= 3) return;
        int cx = e.getChunk().getX() * 16 + 8, cz = e.getChunk().getZ() * 16 + 8;
        int roll = rnd.nextInt(100);
        String type = roll < 55 ? "pomnik" : roll < 85 ? "wieza" : "biedronka";
        Bukkit.getScheduler().runTask(this, () -> {
            int y = w.getHighestBlockYAt(cx, cz, HeightMap.MOTION_BLOCKING_NO_LEAVES);
            if (w.getBlockAt(cx, y, cz).isLiquid()) return;
            build(type, w, cx, y + 1, cz);
        });
    }

    // ====================================================== EVENTY

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        String k = "p." + p.getUniqueId();
        if (!data.contains(k + ".rank")) {
            data.set(k + ".rank", (p.isOp() ? Rank.OP : Rank.GRACZ).name().toLowerCase());
            data.set(k + ".money", 100);
            save();
            p.sendMessage(c("&c&lWitaj w Biedronce v2! &eNa start dostajesz 100" + CUR + ". &7/sklep  /praca  /kasa"));
        }
        applyRank(p);
        for (UUID v : vanished) {
            Player vp = Bukkit.getPlayer(v);
            if (vp != null) p.hidePlayer(this, vp);
        }
        if (rank(p.getUniqueId()) == Rank.SIGMA) {
            e.setJoinMessage(c("&d&lGracz Sigma &f" + p.getName() + " &d&ldolaczyl. Rozstapcie sie."));
            p.getWorld().strikeLightningEffect(p.getLocation());
        } else {
            e.setJoinMessage(c("&7+ " + p.getName() + " wszedl do Biedronki"));
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        disableAll(e.getPlayer());
        awaitingNick.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onChat(AsyncPlayerChatEvent e) {
        Player p = e.getPlayer();
        UUID id = p.getUniqueId();
        if (awaitingNick.containsKey(id)) {
            e.setCancelled(true);
            UUID t = awaitingNick.remove(id);
            String msg = e.getMessage().trim();
            Bukkit.getScheduler().runTask(this, () -> {
                if (msg.equalsIgnoreCase("anuluj")) {
                    p.sendMessage(c("&7Anulowano."));
                    return;
                }
                if (msg.length() > 24) {
                    p.sendMessage(c("&cMax 24 znaki."));
                    return;
                }
                setNick(Bukkit.getOfflinePlayer(t), msg.equalsIgnoreCase("reset") ? null : msg);
                p.sendMessage(c("&aNick zmieniony."));
            });
            return;
        }
        if (data.getBoolean("p." + id + ".muted")) {
            e.setCancelled(true);
            p.sendMessage(c("&cJestes wyciszony."));
            return;
        }
        Rank r = rank(id);
        boolean hide = data.getBoolean("p." + id + ".hidetag");
        String tag = hide ? "" : r.color + "[" + r.label + "] ";
        e.setFormat(tag + "%1$s" + ChatColor.WHITE + ": %2$s");
    }

    @EventHandler
    public void onBreak(BlockBreakEvent e) {
        Player p = e.getPlayer();
        Block b = e.getBlock();
        Material m = b.getType();
        UUID id = p.getUniqueId();
        ItemStack hand = p.getInventory().getItemInMainHand();

        if ("siekiera".equals(idOf(hand)) && Tag.LOGS.isTagged(m)) fellTree(b, hand);

        switch (data.getString("p." + id + ".job", "brak")) {
            case "gornik":
                if (m.name().endsWith("_ORE") || m == Material.ANCIENT_DEBRIS) pay(p, 6, "ruda");
                else if (m == Material.STONE || m == Material.DEEPSLATE || m == Material.COBBLESTONE) pay(p, 1, "kamien");
                break;
            case "drwal":
                if (Tag.LOGS.isTagged(m)) pay(p, 2, "drewno");
                break;
            case "farmer":
                if (b.getBlockData() instanceof Ageable a && a.getAge() == a.getMaximumAge()) pay(p, 3, "zbiory");
                break;
            default:
                break;
        }
        if (p.getGameMode() == GameMode.SURVIVAL && rnd.nextInt(100) < 2) randomFind(p);
    }

    void fellTree(Block start, ItemStack tool) {
        Deque<Block> q = new ArrayDeque<>();
        Set<Block> seen = new HashSet<>();
        q.add(start);
        seen.add(start);
        int count = 0;
        while (!q.isEmpty() && count < 128) {
            Block cur = q.poll();
            for (int dx = -1; dx <= 1; dx++)
                for (int dy = -1; dy <= 1; dy++)
                    for (int dz = -1; dz <= 1; dz++) {
                        Block n = cur.getRelative(dx, dy, dz);
                        if (Tag.LOGS.isTagged(n.getType()) && seen.add(n)) q.add(n);
                    }
            if (cur != start) {
                cur.breakNaturally(tool);
                count++;
            }
        }
    }

    @EventHandler
    public void onFish(PlayerFishEvent e) {
        if (e.getState() != PlayerFishEvent.State.CAUGHT_FISH) return;
        Player p = e.getPlayer();
        if ("rybak".equals(data.getString("p." + p.getUniqueId() + ".job", "brak"))) pay(p, 8, "ryba");
    }

    @EventHandler
    public void onKill(EntityDeathEvent e) {
        Player p = e.getEntity().getKiller();
        if (p == null || !(e.getEntity() instanceof Enemy)) return;
        if ("lowca".equals(data.getString("p." + p.getUniqueId() + ".job", "brak"))) pay(p, 4, "potwor");
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        e.setDeathMessage(c("&c" + String.format(DEATHS[rnd.nextInt(DEATHS.length)], e.getEntity().getName())));
    }

    @EventHandler
    public void onDamage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p && e.getCause() == EntityDamageEvent.DamageCause.FALL) {
            Set<String> s = cheats.get(p.getUniqueId());
            if (s != null && s.contains("nofall")) e.setCancelled(true);
        }
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        ItemStack it = e.getItem();
        String id = idOf(it);
        if (id == null) return;
        Player p = e.getPlayer();
        e.setCancelled(true);
        boolean used = false;
        switch (id) {
            case "karta":
                p.sendMessage(c("&cMoja Biedronka &7- znizka -15% aktywna. Saldo: &e" + money(p.getUniqueId()) + CUR));
                break;
            case "bulka":
                eff(p, PotionEffectType.STRENGTH, 30, 1);
                heal(p, 8);
                used = true;
                break;
            case "ogorek":
                eff(p, PotionEffectType.JUMP_BOOST, 60, 2);
                p.sendMessage(c("&aChrup! Skaczesz jak Sigma."));
                used = true;
                break;
            case "reklamowka":
                p.openInventory(p.getEnderChest());
                break;
            case "wozek":
                if (cd(p, it, 600)) eff(p, PotionEffectType.SPEED, 20, 2);
                break;
            case "kapusta": {
                Block tb = p.getTargetBlockExact(25);
                Location t = tb != null ? tb.getLocation().add(0.5, 1, 0.5)
                        : p.getEyeLocation().add(p.getLocation().getDirection().multiply(8));
                p.getWorld().createExplosion(t, 3f, false, false, p);
                used = true;
                break;
            }
            case "magnes":
                if (cd(p, it, 100))
                    for (Entity en : p.getNearbyEntities(12, 8, 12))
                        if (en instanceof Item) en.teleport(p.getLocation());
                break;
            case "kurczak":
                p.setHealth(maxHp(p));
                p.setFoodLevel(20);
                p.setSaturation(20f);
                used = true;
                break;
            case "zwrot":
                if (cd(p, it, 1200)) {
                    Location l = p.getBedSpawnLocation();
                    if (l == null) l = p.getWorld().getSpawnLocation();
                    p.teleport(l);
                    p.playSound(p.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 1f);
                }
                break;
            case "energetyk":
                eff(p, PotionEffectType.SPEED, 60, 1);
                eff(p, PotionEffectType.HASTE, 60, 1);
                used = true;
                break;
            case "lornetka":
                eff(p, PotionEffectType.NIGHT_VISION, 300, 0);
                used = true;
                break;
            case "papier":
                if (cd(p, it, 40)) p.setVelocity(p.getLocation().getDirection().multiply(2.2).setY(0.4));
                break;
            case "banan":
                eff(p, PotionEffectType.SLOW_FALLING, 60, 0);
                used = true;
                break;
            case "xp":
                p.giveExpLevels(5);
                used = true;
                break;
            case "paragon":
                reward(p);
                used = true;
                break;
            case "jajko":
                pay(p, 10, "Zlote Jajko");
                used = true;
                break;
            case "gluptas":
                p.sendMessage(c("&7" + JOKES[rnd.nextInt(JOKES.length)]));
                break;
            default:
                break;
        }
        if (used) it.setAmount(it.getAmount() - 1);
    }

    boolean cd(Player p, ItemStack it, int ticks) {
        if (p.hasCooldown(it.getType())) return false;
        p.setCooldown(it.getType(), ticks);
        return true;
    }

    void eff(Player p, PotionEffectType t, int sec, int amp) {
        p.addPotionEffect(new PotionEffect(t, sec * 20, amp));
    }

    double maxHp(Player p) {
        return p.getAttribute(Attribute.MAX_HEALTH).getValue();
    }

    void heal(Player p, double hp) {
        p.setHealth(Math.min(maxHp(p), p.getHealth() + hp));
    }

    @EventHandler
    public void onNpc(PlayerInteractEntityEvent e) {
        String role = e.getRightClicked().getPersistentDataContainer().get(ROLE, PersistentDataType.STRING);
        if (role == null) return;
        e.setCancelled(true);
        Player p = e.getPlayer();
        if (role.equals("kasjer")) {
            p.sendMessage(c("&cKasjerka Halina: &fDzien dobry, czy ma Pan karte Moja Biedronka?"));
            openShop(p);
        } else if (role.equals("pomnik")) {
            long now = System.currentTimeMillis();
            if (blessCd.getOrDefault(p.getUniqueId(), 0L) > now) {
                p.sendMessage(c("&6Swiety Villager odpoczywa. Hmm."));
                return;
            }
            blessCd.put(p.getUniqueId(), now + 600000);
            eff(p, PotionEffectType.REGENERATION, 20, 1);
            eff(p, PotionEffectType.LUCK, 300, 1);
            eff(p, PotionEffectType.ABSORPTION, 60, 1);
            pay(p, 10, "blogoslawienstwo");
            p.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, p.getLocation().add(0, 1, 0), 30, 0.5, 0.8, 0.5);
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_CELEBRATE, 1f, 1f);
            p.sendMessage(c("&6&lSwiety Villager: &fHrrmmm. Idz w pokoju, synu."));
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Menu) e.setCancelled(true);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof Menu m)) return;
        e.setCancelled(true);
        if (e.getClickedInventory() == null || e.getClickedInventory() != e.getView().getTopInventory()) return;
        if (!(e.getWhoClicked() instanceof Player p)) return;
        int s = e.getRawSlot();
        switch (m.type) {
            case "shop":
                shopClick(p, m, s);
                break;
            case "panel":
                if (!isOpRank(p)) {
                    p.closeInventory();
                    return;
                }
                if (s >= 0 && s < m.ids.size()) openPlayerMenu(p, m.ids.get(s));
                break;
            case "pm":
                playerMenuClick(p, m, s);
                break;
            case "hack":
                if (!hackAccess(p)) {
                    p.closeInventory();
                    return;
                }
                if (s == 17) disableAll(p);
                else if (s >= 0 && s < CHEATS.length) {
                    boolean on = cheats.getOrDefault(p.getUniqueId(), Collections.emptySet()).contains(CHEATS[s]);
                    setCheat(p, CHEATS[s], !on);
                }
                openHack(p);
                break;
            default:
                break;
        }
    }

    void shopClick(Player p, Menu m, int s) {
        if (s < 0 || s >= offers.size() || s >= 45) return;
        Offer o = offers.get(s);
        int pr = price(p, o.price());
        UUID id = p.getUniqueId();
        if (money(id) < pr) {
            p.sendMessage(c("&cZa malo kasy! Potrzebujesz " + pr + CUR));
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
            return;
        }
        setMoney(id, money(id) - pr);
        give(p, o.stack().clone());
        p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1.2f);
        m.inv.setItem(49, balanceItem(p));
    }

    void playerMenuClick(Player admin, Menu m, int s) {
        if (!isOpRank(admin)) {
            admin.closeInventory();
            return;
        }
        UUID id = m.target;
        OfflinePlayer t = Bukkit.getOfflinePlayer(id);
        Player tp = t.getPlayer();
        String k = "p." + id;
        if (s >= 0 && s < 5) {
            setRank(t, Rank.values()[s]);
        } else {
            switch (s) {
                case 9: data.set(k + ".hidetag", !data.getBoolean(k + ".hidetag")); save(); if (tp != null) applyRank(tp); break;
                case 10:
                    admin.closeInventory();
                    awaitingNick.put(admin.getUniqueId(), id);
                    admin.sendMessage(c("&eNapisz na czacie nowy nick. &7('reset' = nick oryginalny, 'anuluj' = wyjscie)"));
                    return;
                case 11:
                    if (tp != null) { tp.setHealth(maxHp(tp)); tp.setFoodLevel(20); }
                    break;
                case 12:
                    if (tp != null) tp.setGameMode(tp.getGameMode() == GameMode.CREATIVE ? GameMode.SURVIVAL : GameMode.CREATIVE);
                    break;
                case 13:
                    if (tp != null) tp.kickPlayer(c("&cZostales wyrzucony z Biedronki."));
                    admin.closeInventory();
                    return;
                case 14:
                    Bukkit.getBanList(BanList.Type.NAME).addBan(t.getName(), "Zbanowany z Biedronki", null, admin.getName());
                    if (tp != null) tp.kickPlayer(c("&4Dostales bana w Biedronce."));
                    admin.closeInventory();
                    return;
                case 15: data.set(k + ".muted", !data.getBoolean(k + ".muted")); save(); break;
                case 16: setMoney(id, money(id) + 100); save(); break;
                case 17: setMoney(id, money(id) - 100); save(); break;
                case 18: if (tp != null) admin.teleport(tp); break;
                case 19: if (tp != null) tp.teleport(admin); break;
                case 20: if (tp != null) tp.setHealth(0); break;
                case 22: openPanel(admin); return;
                default: return;
            }
        }
        openPlayerMenu(admin, id);
    }

    // ====================================================== KOMENDY

    boolean no(CommandSender s) {
        s.sendMessage(c("&cBrak uprawnien."));
        return true;
    }

    Player tgt(CommandSender s, String[] a, int i) {
        if (a.length > i) {
            Player t = Bukkit.getPlayerExact(a[i]);
            if (t == null) s.sendMessage(c("&cGracz offline."));
            return t;
        }
        if (s instanceof Player pp) return pp;
        s.sendMessage("Podaj gracza.");
        return null;
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        Player pl = s instanceof Player ? (Player) s : null;
        switch (cmd.getName().toLowerCase()) {
            case "adminpanel": {
                if (pl == null || !isOpRank(pl)) return no(s);
                openPanel(pl);
                return true;
            }
            case "ranga": {
                if (!isStaff(s)) return no(s);
                Rank r = a.length > 1 ? Rank.parse(a[1]) : null;
                if (r == null) {
                    s.sendMessage(c("&eUzycie: /ranga <gracz> <op|technik|sigma|gracz|hacker>"));
                    return true;
                }
                setRank(Bukkit.getOfflinePlayer(a[0]), r);
                s.sendMessage(c("&aUstawiono range " + r.label + " dla " + a[0]));
                return true;
            }
            case "tag": {
                if (!isStaff(s)) return no(s);
                if (a.length < 2) {
                    s.sendMessage(c("&eUzycie: /tag <gracz> <ukryj|pokaz>"));
                    return true;
                }
                OfflinePlayer t = Bukkit.getOfflinePlayer(a[0]);
                data.set("p." + t.getUniqueId() + ".hidetag", a[1].equalsIgnoreCase("ukryj"));
                save();
                if (t.getPlayer() != null) applyRank(t.getPlayer());
                s.sendMessage(c("&aGotowe."));
                return true;
            }
            case "nick": {
                if (!isStaff(s)) return no(s);
                if (a.length < 2) {
                    s.sendMessage(c("&eUzycie: /nick <gracz> <nowy nick|reset>"));
                    return true;
                }
                setNick(Bukkit.getOfflinePlayer(a[0]), a[1].equalsIgnoreCase("reset") ? null : a[1]);
                s.sendMessage(c("&aGotowe."));
                return true;
            }
            case "sklep": {
                if (pl == null) return true;
                openShop(pl);
                return true;
            }
            case "praca": {
                if (pl == null) return true;
                List<String> jobs = Arrays.asList("gornik", "drwal", "farmer", "rybak", "lowca", "brak");
                if (a.length == 0 || !jobs.contains(a[0].toLowerCase())) {
                    pl.sendMessage(c("&ePrace: &fgornik &7(rudy)&f, drwal &7(drewno)&f, farmer &7(zbiory)&f, rybak &7(ryby)&f, lowca &7(potwory)&f, brak"));
                    pl.sendMessage(c("&7Uzycie: /praca <nazwa>. Twoja praca: &e" + data.getString("p." + pl.getUniqueId() + ".job", "brak")));
                    return true;
                }
                data.set("p." + pl.getUniqueId() + ".job", a[0].toLowerCase());
                pl.sendMessage(c("&aZatrudniono Cie jako: &e" + a[0].toLowerCase()));
                return true;
            }
            case "kasa": {
                Player t = tgt(s, a, 0);
                if (t == null) return true;
                s.sendMessage(c("&eSaldo " + t.getName() + ": &a" + money(t.getUniqueId()) + CUR));
                return true;
            }
            case "przelew": {
                if (pl == null) return true;
                Player t = a.length > 1 ? Bukkit.getPlayerExact(a[0]) : null;
                int amt;
                try {
                    amt = a.length > 1 ? Integer.parseInt(a[1]) : 0;
                } catch (NumberFormatException ex) {
                    amt = 0;
                }
                if (t == null || amt <= 0 || money(pl.getUniqueId()) < amt) {
                    pl.sendMessage(c("&cUzycie: /przelew <gracz> <kwota> (musisz miec tyle kasy)"));
                    return true;
                }
                setMoney(pl.getUniqueId(), money(pl.getUniqueId()) - amt);
                setMoney(t.getUniqueId(), money(t.getUniqueId()) + amt);
                pl.sendMessage(c("&aWyslano " + amt + CUR + " do " + t.getName()));
                t.sendMessage(c("&aOtrzymales " + amt + CUR + " od " + pl.getName()));
                return true;
            }
            case "dajkase": {
                if (!isStaff(s)) return no(s);
                Player t = a.length > 1 ? Bukkit.getPlayerExact(a[0]) : null;
                if (t == null) {
                    s.sendMessage(c("&eUzycie: /dajkase <gracz> <kwota>"));
                    return true;
                }
                try {
                    setMoney(t.getUniqueId(), money(t.getUniqueId()) + Integer.parseInt(a[1]));
                    s.sendMessage(c("&aGotowe."));
                } catch (NumberFormatException ex) {
                    s.sendMessage(c("&cZla kwota."));
                }
                return true;
            }
            case "hack": {
                if (pl == null || !hackAccess(pl)) return no(s);
                openHack(pl);
                return true;
            }
            case "struktura": {
                if (pl == null || !isStaff(pl)) return no(s);
                if (a.length < 1 || !Arrays.asList("pomnik", "biedronka", "wieza").contains(a[0].toLowerCase())) {
                    pl.sendMessage(c("&eUzycie: /struktura <pomnik|biedronka|wieza>"));
                    return true;
                }
                Location l = pl.getLocation().add(pl.getLocation().getDirection().setY(0).normalize().multiply(8));
                World w = pl.getWorld();
                build(a[0].toLowerCase(), w, l.getBlockX(),
                        w.getHighestBlockYAt(l.getBlockX(), l.getBlockZ(), HeightMap.MOTION_BLOCKING_NO_LEAVES) + 1, l.getBlockZ());
                return true;
            }
            case "heal": {
                if (!isStaff(s)) return no(s);
                Player t = tgt(s, a, 0);
                if (t != null) { t.setHealth(maxHp(t)); t.setFoodLevel(20); s.sendMessage(c("&aWyleczono.")); }
                return true;
            }
            case "feed": {
                if (!isStaff(s)) return no(s);
                Player t = tgt(s, a, 0);
                if (t != null) { t.setFoodLevel(20); t.setSaturation(20f); s.sendMessage(c("&aNakarmiono.")); }
                return true;
            }
            case "fly": {
                if (!isStaff(s)) return no(s);
                Player t = tgt(s, a, 0);
                if (t != null) {
                    t.setAllowFlight(!t.getAllowFlight());
                    s.sendMessage(c("&eFly " + t.getName() + ": " + (t.getAllowFlight() ? "&aON" : "&cOFF")));
                }
                return true;
            }
            case "god": {
                if (!isStaff(s)) return no(s);
                Player t = tgt(s, a, 0);
                if (t != null) {
                    t.setInvulnerable(!t.isInvulnerable());
                    s.sendMessage(c("&eGod " + t.getName() + ": " + (t.isInvulnerable() ? "&aON" : "&cOFF")));
                }
                return true;
            }
            case "vanish": {
                if (pl == null || !isStaff(pl)) return no(s);
                boolean now = vanished.add(pl.getUniqueId());
                if (!now) vanished.remove(pl.getUniqueId());
                for (Player o : Bukkit.getOnlinePlayers()) {
                    if (o.equals(pl)) continue;
                    if (now) o.hidePlayer(this, pl); else o.showPlayer(this, pl);
                }
                pl.sendMessage(c("&eVanish: " + (now ? "&aON" : "&cOFF")));
                return true;
            }
            case "invsee": {
                if (pl == null || !isStaff(pl)) return no(s);
                Player t = tgt(s, a, 0);
                if (t != null) pl.openInventory(t.getInventory());
                return true;
            }
            case "mute":
            case "unmute": {
                if (!isStaff(s)) return no(s);
                if (a.length < 1) {
                    s.sendMessage(c("&eUzycie: /" + cmd.getName() + " <gracz>"));
                    return true;
                }
                data.set("p." + Bukkit.getOfflinePlayer(a[0]).getUniqueId() + ".muted", cmd.getName().equalsIgnoreCase("mute"));
                save();
                s.sendMessage(c("&aGotowe."));
                return true;
            }
            case "bc": {
                if (!isStaff(s)) return no(s);
                Bukkit.broadcastMessage(c("&c&l[Ogloszenie] &f" + String.join(" ", a)));
                return true;
            }
            case "speed": {
                if (pl == null || !isStaff(pl)) return no(s);
                try {
                    float v = Math.max(0f, Math.min(10f, Float.parseFloat(a[0]))) / 10f;
                    pl.setWalkSpeed(v);
                    pl.setFlySpeed(Math.min(1f, v));
                    pl.sendMessage(c("&aSzybkosc: " + a[0]));
                } catch (Exception ex) {
                    pl.sendMessage(c("&eUzycie: /speed <0-10>"));
                }
                return true;
            }
            case "clearinv": {
                if (!isStaff(s)) return no(s);
                Player t = tgt(s, a, 0);
                if (t != null) { t.getInventory().clear(); s.sendMessage(c("&aWyczyszczono.")); }
                return true;
            }
            default:
                return false;
        }
    }
}
