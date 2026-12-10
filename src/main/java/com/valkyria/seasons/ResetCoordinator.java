package com.valkyria.seasons;

import com.valkyria.seasons.api.SeasonResetHandler;
import com.valkyria.seasons.api.SeasonResetHandler.Target;
import org.bukkit.*;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import org.bukkit.plugin.*;
import org.bukkit.plugin.java.JavaPlugin;
import java.io.*;
import java.util.*;

public final class ResetCoordinator implements Listener {
 private enum Phase { INITIAL, ACTIVE, MAINTENANCE, RESETTING, WAITING_FOR_WORLDS, FAILED, PREPARED }
 private final JavaPlugin plugin;
 private final File stateFile;
 private Phase phase;
 private String season;
 private final EnumSet<Target> completed=EnumSet.noneOf(Target.class);
 private String failure="";
 private boolean previewed;
 private Set<String> previewWorldIds=Set.of();
 private Set<String> pinnedWorldIds=Set.of();
 private final String bootId=UUID.randomUUID().toString();
 private String worldMode="";
 private String manualWaitBoot="";
 private boolean manualWorldsConfirmed;
 private final com.mira.core.api.MaintenanceService coreMaintenance;
 private boolean ownsMaintenance;
 private String maintenanceReason(){return "Season "+season+" ended. Preparing the next season.";}
 // Owning modules expose a narrow public method; no arbitrary commands or paths.
 private record Bridge(Plugin owner,Target target) implements SeasonResetHandler {
  public void validate(String id)throws Exception{owner.getClass().getMethod("validateSeasonReset",String.class,String.class).invoke(owner,target.name(),id);}
  public void reset(String id)throws Exception{owner.getClass().getMethod("resetSeasonData",String.class,String.class).invoke(owner,target.name(),id);}
 }
 public ResetCoordinator(JavaPlugin plugin, com.mira.core.api.MaintenanceService coreMaintenance){
  this.coreMaintenance=Objects.requireNonNull(coreMaintenance);
  this.plugin=plugin;stateFile=new File(plugin.getDataFolder(),"reset-state.yml");
  YamlConfiguration y=new YamlConfiguration();
  try{
   if(stateFile.exists())y.load(stateFile);
   phase=Phase.valueOf(y.getString("phase","INITIAL"));
   season=y.getString("season","");
   for(String t:y.getStringList("completed"))completed.add(Target.valueOf(t));
   failure=y.getString("failure","");
   ownsMaintenance=y.getBoolean("owns-core-maintenance",false);
   worldMode=y.getString("world-mode","");
   manualWaitBoot=y.getString("manual-wait-boot","");
   manualWorldsConfirmed=y.getBoolean("manual-worlds-confirmed",false);
   pinnedWorldIds=Set.copyOf(y.getStringList("seasonal-world-ids"));
   if(worldMode.isBlank()&&maintenance()){
    // Never silently switch an already-started legacy reset to manual.
    worldMode=(phase==Phase.MAINTENANCE&&completed.isEmpty())?configuredMode():"automatic";
   }
   if(!worldMode.isBlank()&&!Set.of("manual","automatic").contains(worldMode))throw new IllegalStateException("Invalid persisted world mode");
   if(manualWorldsConfirmed&&(!worldMode.equals("manual")||!completed.containsAll(EnumSet.allOf(Target.class))))throw new IllegalStateException("Invalid manual confirmation journal");
   if(phase==Phase.RESETTING){phase=Phase.FAILED;failure="Interrupted reset; review handlers before retry.";}
  }catch(Exception e){phase=Phase.FAILED;season="";failure="Unreadable reset journal; administrator repair required.";}
  plugin.getServer().getPluginManager().registerEvents(this,plugin);
  if(maintenance()){ensureCoreMaintenance();if(!season.isBlank())writeGuide();}
  else releaseCoreMaintenance();
  Bukkit.getScheduler().runTaskTimer(plugin,()->{if(maintenance())ensureCoreMaintenance();},20L,20L);
 }
 private void persist(){
  YamlConfiguration y=new YamlConfiguration();y.set("phase",phase.name());y.set("season",season);
  y.set("completed",completed.stream().map(Enum::name).toList());y.set("failure",failure);y.set("owns-core-maintenance",ownsMaintenance);y.set("world-mode",worldMode);y.set("manual-wait-boot",manualWaitBoot);y.set("manual-worlds-confirmed",manualWorldsConfirmed);y.set("seasonal-world-ids",pinnedWorldIds.stream().sorted().toList());
  try{AtomicYaml.save(y,stateFile);}catch(IOException e){phase=Phase.FAILED;throw new IllegalStateException("Cannot persist reset journal",e);}
 }
 public boolean maintenance(){return phase==Phase.MAINTENANCE||phase==Phase.RESETTING||phase==Phase.WAITING_FOR_WORLDS||phase==Phase.FAILED||phase==Phase.PREPARED;}
 public boolean canStart(){return phase==Phase.INITIAL||phase==Phase.PREPARED;}
 private void ensureCoreMaintenance(){
  if(coreMaintenance.enabled())return;
  ownsMaintenance=true;persist();
  coreMaintenance.clearSchedule("ValkyriaSeasons");
  coreMaintenance.enable("ValkyriaSeasons",maintenanceReason());
 }
 private void releaseCoreMaintenance(){
  if(!ownsMaintenance)return;
  if(coreMaintenance.enabled()&&coreMaintenance.reason().orElse("").equals(maintenanceReason()))
   coreMaintenance.disable("ValkyriaSeasons");
  ownsMaintenance=false;persist();
 }
 public void started(){phase=Phase.ACTIVE;previewed=false;persist();releaseCoreMaintenance();}
 private String configuredMode(){
  String mode=plugin.getConfig().getString("world-reset.mode","manual").trim().toLowerCase(Locale.ROOT);
  if(!Set.of("manual","automatic").contains(mode))throw new IllegalStateException("world-reset.mode must be manual or automatic");
  return mode;
 }
 private boolean manual(){return "manual".equals(worldMode);}
 private void writeGuide(){
  try{SeasonSetup.resetGuide(plugin,season,worldMode);}catch(IOException ex){plugin.getLogger().severe("Could not write reset guide: "+ex.getMessage());}
 }
 public void ended(String id){
  if(id.equals(season)&&maintenance()){ensureCoreMaintenance();return;}
  if(maintenance())throw new IllegalStateException("Another reset is already pending");
  worldMode=configuredMode();manualWaitBoot="";manualWorldsConfirmed=false;pinnedWorldIds=Set.of();
  season=id;phase=Phase.MAINTENANCE;completed.clear();failure="";previewed=false;persist();
  ensureCoreMaintenance();writeGuide();
 }
 @EventHandler(priority=EventPriority.HIGHEST)
 public void login(PlayerLoginEvent e){
  if(!maintenance())return;
  if(phase==Phase.RESETTING||phase==Phase.WAITING_FOR_WORLDS||phase==Phase.FAILED){
   e.disallow(PlayerLoginEvent.Result.KICK_OTHER,"Season reset in progress or requires recovery.");return;
  }
  // Core owns ordinary maintenance access and MOTD. Fail closed if it was manually disabled.
  if(!coreMaintenance.enabled())e.disallow(PlayerLoginEvent.Result.KICK_OTHER,"Season maintenance is being restored.");
 }
 private static boolean world(Target t){return t==Target.OVERWORLD||t==Target.NETHER||t==Target.END;}
 public Set<String> seasonalWorldIds(String id){
  if(!maintenance()||!season.equals(id))throw new IllegalStateException("No matching pending season");
  List<String> names;
  List<String> protectedNames=new ArrayList<>(plugin.getConfig().getStringList("world-reset.protected-worlds"));
  if(manual())names=plugin.getConfig().getStringList("world-reset.seasonal-worlds");
  else{
   Plugin owner=worlds();
   if(!(owner instanceof JavaPlugin w))throw new IllegalStateException("Invalid Worlds plugin");
   names=w.getConfig().getStringList("worlds");
   protectedNames.addAll(w.getConfig().getStringList("protected-worlds"));
  }
  if(names.isEmpty()||new HashSet<>(names).size()!=names.size())throw new IllegalStateException("Configure explicit unique world-reset.seasonal-worlds in ValkyriaSeasons/config.yml (manual mode), or Worlds targets (automatic mode)");
  Set<String> ids=new HashSet<>();
  EnumSet<World.Environment> envs=EnumSet.noneOf(World.Environment.class);
  java.nio.file.Path container=Bukkit.getWorldContainer().toPath().toAbsolutePath().normalize();
  for(String name:names){
   if(name==null||name.isBlank())throw new IllegalStateException("Blank seasonal world selector");
   List<World> matches=new ArrayList<>();
   for(World w:Bukkit.getWorlds()){
    boolean match=w.getName().equals(name)||w.getUID().toString().equals(name);
    if(!manual()&&name.matches("[A-Za-z0-9_-]{1,64}")){
     java.nio.file.Path folder=w.getWorldFolder().toPath().toAbsolutePath().normalize();
     match=match||folder.startsWith(container.resolve(name));
    }
    if(match)matches.add(w);
   }
   if(matches.isEmpty())throw new IllegalStateException("Seasonal world not loaded: "+name);
   for(World w:matches){
    if(protectedNames.stream().anyMatch(n->n.equalsIgnoreCase(w.getName())||n.equalsIgnoreCase(w.getUID().toString())||n.equalsIgnoreCase(w.getKey().toString())))throw new IllegalStateException("Protected seasonal world: "+w.getName());
    if(!Set.of(World.Environment.NORMAL,World.Environment.NETHER,World.Environment.THE_END).contains(w.getEnvironment()))throw new IllegalStateException("Unsupported seasonal dimension: "+w.getName());
    ids.add(w.getUID().toString());envs.add(w.getEnvironment());
   }
  }
  if(!envs.containsAll(EnumSet.of(World.Environment.NORMAL,World.Environment.NETHER,World.Environment.THE_END)))throw new IllegalStateException("Select loaded Overworld, Nether and End explicitly. Use /season worlds to list names and UUIDs.");
  if(!pinnedWorldIds.isEmpty()&&!pinnedWorldIds.equals(ids))throw new IllegalStateException("Seasonal world scope differs from the pinned reset journal");
  return Set.copyOf(ids);
 }
 private static String cause(Throwable e){
  while(e.getCause()!=null&&(e instanceof java.lang.reflect.InvocationTargetException||e.getMessage()==null))e=e.getCause();
  return e.getClass().getSimpleName()+": "+Objects.toString(e.getMessage(),"No details");
 }
 private boolean validateAll(CommandSender sender,Map<Target,SeasonResetHandler> handlers){
  boolean ok=true;
  if(!Bukkit.getOnlinePlayers().isEmpty()){
   sender.sendMessage("Disconnect all players before validation.");return false;
  }
  try{previewWorldIds=seasonalWorldIds(season);sender.sendMessage("Seasonal world UUID scope: "+previewWorldIds);}
  catch(Exception e){sender.sendMessage("WORLD SCOPE: BLOCKED - "+cause(e));ok=false;}
  for(Target t:Target.values()){
   String label=t+" ("+t.owner()+"): ";
   if(completed.contains(t)){sender.sendMessage(label+"DONE");continue;}
   if(t==Target.TWILIGHT&&Bukkit.getPluginManager().getPlugin(t.owner())==null){sender.sendMessage(label+"NOT INSTALLED (optional)");continue;}
   if(manual()&&world(t)){sender.sendMessage(label+"MANUAL RESTORE REQUIRED");continue;}
   try{
    SeasonResetHandler h=handlers.get(t);
    if(h==null)throw new IllegalStateException("Missing handler");
    h.validate(season);sender.sendMessage(label+"PASS");
   }catch(Exception e){sender.sendMessage(label+"BLOCKED - "+cause(e));ok=false;}
  }
  sender.sendMessage(ok?"Preflight passed. No data changed by validation.":"Preflight blocked. No reset handlers executed.");
  return ok;
 }
 private Plugin worlds(){
  Plugin w=Bukkit.getPluginManager().getPlugin("ValkyriaWorlds");
  if(w==null||!w.isEnabled())throw new IllegalStateException("ValkyriaWorlds unavailable");
  return w;
 }
 private boolean worldComplete()throws Exception{
  Plugin w=worlds();
  return Boolean.TRUE.equals(w.getClass().getMethod("seasonRestoreComplete",String.class).invoke(w,season));
 }
 private void requestWorlds()throws Exception{
  Plugin w=worlds();
  w.getClass().getMethod("requestSeasonRestore",String.class).invoke(w,season);
 }
 private Map<Target,SeasonResetHandler> handlers(){
  Map<Target,SeasonResetHandler> out=new EnumMap<>(Target.class);
  for(RegisteredServiceProvider<SeasonResetHandler> reg:Bukkit.getServicesManager().getRegistrations(SeasonResetHandler.class)){
   SeasonResetHandler h=reg.getProvider();Target t=h.target();
   if(t==null||!reg.getPlugin().isEnabled()||!t.owner().equals(reg.getPlugin().getName()))continue;
   if(out.putIfAbsent(t,h)!=null)throw new IllegalStateException("Duplicate handler for "+t);
  }
  for(Target t:Target.values())if(!out.containsKey(t)){
   Plugin owner=Bukkit.getPluginManager().getPlugin(t.owner());
   if(owner==null||!owner.isEnabled())continue;
   try{owner.getClass().getMethod("validateSeasonReset",String.class,String.class);owner.getClass().getMethod("resetSeasonData",String.class,String.class);out.put(t,new Bridge(owner,t));}catch(NoSuchMethodException ignored){}
  }
  return out;
 }
 private boolean confirmManualWorlds(CommandSender s,String[] a){
  if(!(s instanceof ConsoleCommandSender)){s.sendMessage("Console only.");return true;}
  if(a.length!=4||!a[3].equals(season)){s.sendMessage("Use /season reset worlds confirm "+season);return true;}
  if(!manual()||phase!=Phase.WAITING_FOR_WORLDS||manualWaitBoot.isBlank()||bootId.equals(manualWaitBoot)){
   s.sendMessage("Manual world confirmation requires a pending manual reset and a subsequent server restart.");return true;
  }
  if(!Bukkit.getOnlinePlayers().isEmpty()){s.sendMessage("All players must disconnect.");return true;}
  for(Target t:Target.values())if(!world(t)&&!completed.contains(t)){s.sendMessage("Non-world reset incomplete: "+t);return true;}
  try{
   ensureCoreMaintenance();
   completed.addAll(EnumSet.of(Target.OVERWORLD,Target.NETHER,Target.END));
   manualWorldsConfirmed=true;phase=Phase.PREPARED;failure="";persist();
   plugin.getLogger().warning("Operator attested manual restoration of all three seasonal dimensions for "+season+"; map contents were not independently verified.");
   s.sendMessage("Manual world restoration acknowledged (not verified). Inspect the restored map with bypass access before /season start.");
  }catch(Exception ex){phase=Phase.FAILED;plugin.getLogger().log(java.util.logging.Level.SEVERE,"Could not persist manual confirmation",ex);}
  return true;
 }
 public boolean command(CommandSender s,String[] a){
  String cmd=a[0].toLowerCase(Locale.ROOT);
  if(cmd.equals("worlds")){
   for(World w:Bukkit.getWorlds())s.sendMessage(w.getName()+" | "+w.getEnvironment()+" | "+w.getUID()+" | "+w.getWorldFolder());
   return true;
  }
  if(cmd.equals("status")){
   s.sendMessage("Season reset: "+phase+" | "+season+" | world mode "+worldMode+" | completed "+completed.size()+"/"+Target.values().length);
   if(!failure.isBlank())s.sendMessage("Failure: "+failure);return true;
  }
  if(!cmd.equals("reset"))return false;
  if(a.length>=3&&a[1].equalsIgnoreCase("worlds")&&a[2].equalsIgnoreCase("confirm"))return confirmManualWorlds(s,a);
  if(a.length!=2){s.sendMessage("/season reset preview | confirm | worlds confirm <ended-season-id>");return true;}
  if(!maintenance()||phase==Phase.PREPARED||phase==Phase.RESETTING||season.isBlank()){s.sendMessage("No eligible ended season.");return true;}
  try{
   if(manual()&&phase==Phase.WAITING_FOR_WORLDS){s.sendMessage("Manual map restoration pending. Follow RESET-GUIDE.txt, restart, then /season reset worlds confirm "+season);return true;}
   Map<Target,SeasonResetHandler> handlers=handlers();
   if(a[1].equalsIgnoreCase("preview")){
    previewed=validateAll(s,handlers);return true;
   }
   if(!a[1].equalsIgnoreCase("confirm")||!previewed){s.sendMessage("Run /season reset preview first.");return true;}
   previewed=false;
   if(!(s instanceof org.bukkit.command.ConsoleCommandSender)){s.sendMessage("Run confirmation from the server console during maintenance.");return true;}
   if(!Bukkit.getOnlinePlayers().isEmpty()){s.sendMessage("All players, including maintenance bypass users, must disconnect before confirmation. Run preview again when empty.");return true;}
   ensureCoreMaintenance();
   Set<String> previouslyPreviewed=previewWorldIds;
   if(!validateAll(s,handlers))return true;
   if(!previouslyPreviewed.equals(previewWorldIds)){s.sendMessage("World scope changed; run a fresh preview.");return true;}
   // Freeze leaderboard standings before any publisher loses seasonal data.
   Plugin leaderboard=Bukkit.getPluginManager().getPlugin("ValkyriaLeaderboards");
   if(leaderboard==null||!leaderboard.isEnabled())throw new IllegalStateException("Leaderboard archive provider unavailable");
   leaderboard.getClass().getMethod("archiveSeasonStandings",String.class).invoke(leaderboard,season);
   pinnedWorldIds=previewWorldIds;
   phase=Phase.RESETTING;failure="";persist();
   for(Target t:Target.values())if(!completed.contains(t)){
    if(t==Target.TWILIGHT&&Bukkit.getPluginManager().getPlugin(t.owner())==null){completed.add(t);persist();continue;}
    if(world(t)&&manual()){
     manualWaitBoot=bootId;phase=Phase.WAITING_FOR_WORLDS;persist();
     writeGuide();s.sendMessage("Plugin data reset complete. STOP the server, restore the map manually, restart and confirm with /season reset worlds confirm "+season+". All logins remain blocked.");return true;
    }
    if(world(t)&&!worldComplete()){
     phase=Phase.WAITING_FOR_WORLDS;persist();
     requestWorlds();
     s.sendMessage("World restoration requested. Run the offline helper season-restore after shutdown; restart and repeat preview/confirm.");
     return true;
    }
    try{handlers.get(t).reset(season);}catch(Exception e){throw new IllegalStateException(t+" ("+t.owner()+"): "+cause(e),e);}
    completed.add(t);persist();
   }
   phase=Phase.PREPARED;persist();s.sendMessage("Season reset completed. Use /season start <id> <duration>.");
  }catch(Exception e){
   phase=Phase.FAILED;failure=cause(e);
   try{persist();}catch(Exception ignored){}
   plugin.getLogger().log(java.util.logging.Level.SEVERE,"Season reset blocked",e);s.sendMessage("Reset blocked: "+failure);
  }
  return true;
 }
}
