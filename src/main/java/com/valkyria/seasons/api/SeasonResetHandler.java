package com.valkyria.seasons.api;
/** Implement only in the owning module. Reset must be idempotent for a season ID.
 * No filesystem paths or arbitrary command strings are accepted by the coordinator.
 * A handler may return only after its reset has been durably completed.
 */
public interface SeasonResetHandler {
 enum Target {
  FACTIONS("ValkyriaFactions"), ECONOMY("ValkyriaCore"), INVENTORIES("ValkyriaCore"),
  ENDER_CHESTS("ValkyriaEnderchests"), EXPERIENCE("ValkyriaCore"), HOMES("ValkyriaHomes"),
  AUCTION_HOUSE("ValkyriaAuctionHouse"), BOUNTIES("ValkyriaBounties"),
  LOADERS("ValkyriaLoaders"), SPAWNERS("ValkyriaSpawners"), COLLECTORS("ValkyriaCollectors"),
  PLAYER_WARPS("ValkyriaWarps"), SEASONAL_LEADERBOARDS("ValkyriaLeaderboards"),
  SEASONAL_STATISTICS("ValkyriaCore"), TWILIGHT("ValkyriaTwilight"), OVERWORLD("ValkyriaWorlds"), NETHER("ValkyriaWorlds"), END("ValkyriaWorlds");
  private final String owner;
  Target(String owner){this.owner=owner;}
  public String owner(){return owner;}
 }
 Target target();
 /** Read-only preflight; throw if reset cannot safely run. */
 void validate(String endedSeasonId)throws Exception;
 /** Durably reset only the designated seasonal data. */
 void reset(String endedSeasonId)throws Exception;
}
