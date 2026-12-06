package me.luisgamedev.betterhorses.listeners;
import me.luisgamedev.betterhorses.api.BetterHorseKeys;
import me.luisgamedev.betterhorses.growing.GrowthState;
import me.luisgamedev.betterhorses.growing.HorseGrowthData;
import me.luisgamedev.betterhorses.growing.HorseGrowthData.Availability;
import org.bukkit.entity.*;
import org.bukkit.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import me.luisgamedev.betterhorses.api.BetterHorsesAPI;
import me.luisgamedev.betterhorses.language.LanguageManager;
import me.luisgamedev.betterhorses.commands.DespawnCommand;
import me.luisgamedev.betterhorses.commands.RespawnCommand;
import me.luisgamedev.betterhorses.commands.HorseNeuterCommand;
import me.luisgamedev.betterhorses.api.events.BetterHorseSpawnEvent;
import me.luisgamedev.betterhorses.api.events.BetterHorseNeuterEvent;
import me.luisgamedev.betterhorses.utils.HorseItemTransaction;
import sun.misc.Unsafe;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.bukkit.inventory.*;
import java.lang.reflect.*;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import static me.luisgamedev.betterhorses.listeners.TraitLifecycleRegressionTest.*;

class HorseItemTransactionRegressionTest {
  public static class AuditLanguage extends LanguageManager {
    public AuditLanguage(){super(null,null);}
    @Override public String getRaw(String key){return getRaw((OfflinePlayer)null,key);}
    @Override public String getRaw(OfflinePlayer p,String key){return switch(key){case "messages.gender-male"->"male";case "messages.gender-female"->"female";default->key;};}
    @Override public String getFormattedRaw(OfflinePlayer p,String key,Object... replacements){String value=key.equals("messages.horse-item-name")?"%name% %gender%":key;for(int i=0;i+1<replacements.length;i+=2)value=value.replace(String.valueOf(replacements[i]),String.valueOf(replacements[i+1]));return value;}
    @Override public void send(Player p,String key){}
    @Override public void sendFormatted(Player p,String key,Object... replacements){}
  }
  static void initializeParser(LanguageManager language) throws Exception {
    field(LanguageManager.class,"miniMessage").set(language,net.kyori.adventure.text.minimessage.MiniMessage.miniMessage());
    field(LanguageManager.class,"legacySerializer").set(language,net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.builder().character('§').hexColors().useUnusualXRepeatedCharacterHexFormat().build());
  }
  static void prepareApi(Fixture f) throws Exception {
    f.config.set("settings.horse-item-lore-layout",List.of());
    // Exercise the supported invalid-material fallback without a native registry bootstrap.
    f.config.set("settings.horse-item", "TEST_UNKNOWN_MATERIAL");
    f.plugin.language=(AuditLanguage)((Unsafe)field(Unsafe.class,"theUnsafe").get(null)).allocateInstance(AuditLanguage.class);
    initializeParser(f.plugin.language);
    ItemFactory factory=proxy(ItemFactory.class,(target,method,args)->switch(method.getName()){
      case "getItemMeta" -> {
        PersistentDataContainer pdc=data(new HashMap<>()); Map<String,Object> values=new HashMap<>();
        yield proxy(ItemMeta.class,(mt,mm,ma)->switch(mm.getName()){
          case "getPersistentDataContainer"->pdc;
          case "clone"->mt;
          case "setDisplayName"->{values.put("name",ma[0]);yield null;}
          case "getDisplayName"->values.get("name");
          default->zero(mm.getReturnType());
        });
      }
      case "equals" -> args[0]==args[1];
      case "isApplicable" -> true;
      case "updateMaterial" -> args[1];
      case "asMetaFor", "ensureServerConversions" -> args[0];
      default -> zero(method.getReturnType());
    });
    Server original=Bukkit.getServer();
    field(Bukkit.class,"server").set(null,proxy(Server.class,(target,method,args)->method.getName().equals("getItemFactory")?factory:method.getName().equals("getOfflinePlayer")?f.player.handle:method.invoke(original,args)));
  }
  static void hookEvent(java.util.function.Consumer<org.bukkit.event.Event> action) throws Exception {
    Server original=Bukkit.getServer();
    org.bukkit.plugin.PluginManager manager=proxy(org.bukkit.plugin.PluginManager.class,(target,method,args)->{
      if(method.getName().equals("callEvent")) action.accept((org.bukkit.event.Event)args[0]);
      return zero(method.getReturnType());
    });
    field(Bukkit.class,"server").set(null,proxy(Server.class,(target,method,args)->method.getName().equals("getPluginManager")?manager:method.invoke(original,args)));
  }

  private static ItemStack horseItem(Fixture f) {
    return BetterHorsesAPI.createHorseItem(20,.2,.7,"male","named",null,null,false,"none",false,10,null);
  }
  private static ItemStack ownedHorseItem(Fixture f,Player originalOwner) throws Exception {
    ItemStack item=BetterHorsesAPI.createHorseItem(20,.2,.7,"male","named",originalOwner,null,false,"none",false,10,null);
    // The shared fixture otherwise maps every offline UUID to the respawner,
    // hiding the old behavior that restored the item's previous owner.
    Server original=Bukkit.getServer();
    field(Bukkit.class,"server").set(null,proxy(Server.class,(target,method,args)->
        method.getName().equals("getOfflinePlayer")?originalOwner:method.invoke(original,args)));
    return item;
  }
  private static AtomicReference<AnimalTamer> captureNativeOwner(Actor<Horse> horse) throws Exception {
    AtomicReference<AnimalTamer> owner=new AtomicReference<>();
    Horse captured=proxy(Horse.class,(target,method,args)->switch(method.getName()) {
      case "setOwner"->{owner.set((AnimalTamer)args[0]);yield null;}
      case "getOwner"->owner.get();
      default->horse.invoke(target,method,args);
    });
    field(Actor.class,"handle").set(horse,captured);
    return owner;
  }
  @Test void respawnerBecomesNativeAndStoredOwnerAndRecaptureKeepsTheNewOwner() throws Exception {
    try(Fixture f=new Fixture()) {
      prepareApi(f);
      Actor<Player> previous=f.actor(Player.class);
      ItemStack item=ownedHorseItem(f,previous.handle);
      Actor<Horse> restored=f.actor(Horse.class);
      AtomicReference<AnimalTamer> owner=captureNativeOwner(restored);
      f.spawnResult=restored;
      assertSame(restored.handle,BetterHorsesAPI.toHorse(item,f.player.handle));
      assertSame(f.player.handle,owner.get());
      assertEquals(f.player.id.toString(),restored.values.get(BetterHorseKeys.OWNER));
      assertEquals(previous.id.toString(),item.getItemMeta().getPersistentDataContainer().get(BetterHorseKeys.OWNER,PersistentDataType.STRING));
      ItemStack recaptured=BetterHorsesAPI.toItem(restored.handle,previous.handle);
      assertNotNull(recaptured);
      assertEquals(f.player.id.toString(),recaptured.getItemMeta().getPersistentDataContainer().get(BetterHorseKeys.OWNER,PersistentDataType.STRING));
    }
  }
  @Test void missingOrMalformedStoredOwnersStillAssignTheRespawningPlayer() throws Exception {
    for(String storedOwner:new String[]{null,"not-a-uuid",""}) try(Fixture f=new Fixture()) {
      prepareApi(f);
      ItemStack item=horseItem(f);
      ItemMeta meta=item.getItemMeta();
      if(storedOwner!=null) meta.getPersistentDataContainer().set(BetterHorseKeys.OWNER,PersistentDataType.STRING,storedOwner);
      item.setItemMeta(meta);
      Actor<Horse> restored=f.actor(Horse.class);
      AtomicReference<AnimalTamer> owner=captureNativeOwner(restored);
      f.spawnResult=restored;
      assertSame(restored.handle,BetterHorsesAPI.toHorse(item,f.player.handle));
      assertSame(f.player.handle,owner.get());
      assertEquals(f.player.id.toString(),restored.values.get(BetterHorseKeys.OWNER));
      assertEquals(storedOwner,item.getItemMeta().getPersistentDataContainer().get(BetterHorseKeys.OWNER,PersistentDataType.STRING));
    }
  }
  @Test void rightClickRespawnTransfersBothOwnersToThePlayerUsingTheItem() throws Exception {
    try(Fixture f=new Fixture()) {
      prepareApi(f);
      f.config.set("settings.allow-rightclick-spawn",true);
      f.held=ownedHorseItem(f,f.actor(Player.class).handle);
      Actor<Horse> restored=f.actor(Horse.class);
      AtomicReference<AnimalTamer> owner=captureNativeOwner(restored);
      f.spawnResult=restored;
      var click=new org.bukkit.event.player.PlayerInteractEvent(f.player.handle,org.bukkit.event.block.Action.RIGHT_CLICK_AIR,f.held,null,org.bukkit.block.BlockFace.SELF,EquipmentSlot.HAND);
      new RightClickListener().onRightClick(click);
      assertTrue(restored.valid);
      assertEquals(0,f.held.getAmount());
      assertSame(f.player.handle,owner.get());
      assertEquals(f.player.id.toString(),restored.values.get(BetterHorseKeys.OWNER));
    }
  }
  @Test void cancelledOwnershipTransferPreservesTheSourceForASuccessfulCommandRetry() throws Exception {
    try(Fixture f=new Fixture()) {
      prepareApi(f);
      Actor<Player> previous=f.actor(Player.class);
      f.held=ownedHorseItem(f,previous.handle);
      Actor<Horse> restored=f.actor(Horse.class);
      AtomicReference<AnimalTamer> owner=captureNativeOwner(restored);
      f.spawnResult=restored;
      AtomicInteger events=new AtomicInteger();
      hookEvent(event->{if(event instanceof BetterHorseSpawnEvent e) {
        events.incrementAndGet();
        assertSame(f.player.handle,e.getHorse().getOwner());
        assertEquals(f.player.id.toString(),e.getHorse().getPersistentDataContainer().get(BetterHorseKeys.OWNER,PersistentDataType.STRING));
        assertEquals(previous.id.toString(),e.getSourceItem().getItemMeta().getPersistentDataContainer().get(BetterHorseKeys.OWNER,PersistentDataType.STRING));
        e.setCancelled(true);
      }});
      assertTrue(RespawnCommand.spawnHorseFromItem(f.player.handle));
      assertEquals(1,events.get());
      assertFalse(restored.valid);
      assertSame(f.player.handle,owner.get());
      assertEquals(1,f.held.getAmount());
      assertEquals(previous.id.toString(),f.held.getItemMeta().getPersistentDataContainer().get(BetterHorseKeys.OWNER,PersistentDataType.STRING));
      Actor<Horse> next=f.actor(Horse.class);
      AtomicReference<AnimalTamer> nextOwner=captureNativeOwner(next);
      f.spawnResult=next;
      hookEvent(event->{});
      assertTrue(RespawnCommand.spawnHorseFromItem(f.player.handle));
      assertTrue(next.valid);
      assertEquals(0,f.held.getAmount());
      assertSame(f.player.handle,nextOwner.get());
      assertEquals(f.player.id.toString(),next.values.get(BetterHorseKeys.OWNER));
    }
  }
  @Test void invalidHorseDataDoesNotChangeTheSourceItemsOwner() throws Exception {
    try(Fixture f=new Fixture()) {
      prepareApi(f);
      Actor<Player> previous=f.actor(Player.class);
      ItemStack item=ownedHorseItem(f,previous.handle);
      ItemMeta meta=item.getItemMeta();
      meta.getPersistentDataContainer().remove(BetterHorseKeys.HEALTH);
      item.setItemMeta(meta);
      assertNull(BetterHorsesAPI.toHorse(item,f.player.handle));
      assertEquals(1,item.getAmount());
      assertEquals(previous.id.toString(),item.getItemMeta().getPersistentDataContainer().get(BetterHorseKeys.OWNER,PersistentDataType.STRING));
    }
  }
  @Test void itemSnapshotPreservesHalfAnIntervalWithoutPausingTheLiveMount() throws Exception {
    try(Fixture f=new Fixture()) {
      prepareApi(f);
      f.config.set("horse-growth-settings.enabled",true);
      f.config.set("horse-growth-settings.time-until-adult",3);
      HorseGrowthData.write(f.horse.data,new GrowthState(5,10000L,System.currentTimeMillis()),Availability.MOUNTED);
      ItemStack item=BetterHorsesAPI.toItem(f.horse.handle,null);
      assertNotNull(item);
      PersistentDataContainer stored=item.getItemMeta().getPersistentDataContainer();
      assertEquals(5,stored.get(BetterHorseKeys.GROWTH_STAGE,PersistentDataType.INTEGER));
      assertEquals(10000L,stored.get(BetterHorseKeys.GROWTH_PROGRESS_MILLIS,PersistentDataType.LONG));
      assertEquals(Availability.DESPAWNED,HorseGrowthData.availability(stored));
      assertEquals(Availability.MOUNTED,HorseGrowthData.availability(f.horse.data));
      assertTrue(f.horse.valid);
    }
  }
  @Test void respawningWithDespawnedGrowthDisabledRetainsExactlyHalfAnInterval() throws Exception {
    try(Fixture f=new Fixture()) {
      prepareApi(f);
      f.config.set("horse-growth-settings.enabled",true);
      f.config.set("horse-growth-settings.time-until-adult",3);
      ItemStack item=BetterHorsesAPI.createHorseItem(20,.2,.7,"male",null,null,null,false,"none",false,5,null);
      ItemMeta meta=item.getItemMeta();
      GrowthState paused=new GrowthState(5,10000L,System.currentTimeMillis()-600000L);
      HorseGrowthData.write(meta.getPersistentDataContainer(),paused,Availability.DESPAWNED);
      item.setItemMeta(meta);
      Actor<Horse> restored=f.actor(Horse.class);f.spawnResult=restored;
      assertSame(restored.handle,BetterHorsesAPI.toHorse(item,f.player.handle));
      assertEquals(5,restored.values.get(BetterHorseKeys.GROWTH_STAGE));
      assertEquals(10000L,restored.values.get(BetterHorseKeys.GROWTH_PROGRESS_MILLIS));
      assertEquals(Availability.LOADED,HorseGrowthData.availability(restored.data));
      PersistentDataContainer source=item.getItemMeta().getPersistentDataContainer();
      assertEquals(paused.updatedAt(),source.get(BetterHorseKeys.GROWTH_UPDATED_AT,PersistentDataType.LONG));
      assertEquals(10000L,source.get(BetterHorseKeys.GROWTH_PROGRESS_MILLIS,PersistentDataType.LONG));
    }
  }
  @Test void snapshottingALegacyOccupiedMountKeepsItsPausedStage() throws Exception {
    try(Fixture f=new Fixture()) {
      prepareApi(f);
      f.config.set("horse-growth-settings.enabled",true);
      f.horse.values.put(BetterHorseKeys.GROWTH_STAGE,5);
      f.horse.values.put(BetterHorseKeys.GROWTH_UPDATED_AT,1L);
      ItemStack item=BetterHorsesAPI.toItem(f.horse.handle,null);
      assertNotNull(item);
      assertEquals(5,item.getItemMeta().getPersistentDataContainer().get(BetterHorseKeys.GROWTH_STAGE,PersistentDataType.INTEGER));
      assertEquals(0L,item.getItemMeta().getPersistentDataContainer().get(BetterHorseKeys.GROWTH_PROGRESS_MILLIS,PersistentDataType.LONG));
    }
  }
  @Test void enablingDespawnedGrowthCatchesUpOnTheReplacementWithoutMutatingItsSource() throws Exception {
    try(Fixture f=new Fixture()) {
      prepareApi(f);
      f.config.set("horse-growth-settings.enabled",true);
      f.config.set("horse-growth-settings.time-until-adult",3);
      f.config.set("horse-growth-settings.grow-while-despawned",true);
      ItemStack item=BetterHorsesAPI.createHorseItem(20,.2,.7,"male",null,null,null,false,"none",false,5,null);
      ItemMeta meta=item.getItemMeta();
      GrowthState stored=new GrowthState(5,10000L,System.currentTimeMillis()-35000L);
      HorseGrowthData.write(meta.getPersistentDataContainer(),stored,Availability.DESPAWNED);
      item.setItemMeta(meta);
      Actor<Horse> restored=f.actor(Horse.class);f.spawnResult=restored;
      assertSame(restored.handle,BetterHorsesAPI.toHorse(item,f.player.handle));
      assertEquals(7,restored.values.get(BetterHorseKeys.GROWTH_STAGE));
      long partial=(long)restored.values.get(BetterHorseKeys.GROWTH_PROGRESS_MILLIS);
      assertTrue(partial>=5000L&&partial<10000L,"Residual progress must survive catch-up: "+partial);
      assertEquals(5,item.getItemMeta().getPersistentDataContainer().get(BetterHorseKeys.GROWTH_STAGE,PersistentDataType.INTEGER));
      assertEquals(stored.updatedAt(),item.getItemMeta().getPersistentDataContainer().get(BetterHorseKeys.GROWTH_UPDATED_AT,PersistentDataType.LONG));
    }
  }
  @Test void cancelledSpawnRetainsTheSourceGrowthClockForTheNextAttempt() throws Exception {
    try(Fixture f=new Fixture()) {
      prepareApi(f);
      f.config.set("horse-growth-settings.enabled",true);
      f.held=BetterHorsesAPI.createHorseItem(20,.2,.7,"male",null,null,null,false,"none",false,5,null);
      ItemMeta meta=f.held.getItemMeta();
      GrowthState stored=new GrowthState(5,10000L,System.currentTimeMillis()-600000L);
      HorseGrowthData.write(meta.getPersistentDataContainer(),stored,Availability.DESPAWNED);
      f.held.setItemMeta(meta);
      Actor<Horse> restored=f.actor(Horse.class);f.spawnResult=restored;
      hookEvent(event->{if(event instanceof BetterHorseSpawnEvent e)e.setCancelled(true);});
      assertTrue(RespawnCommand.spawnHorseFromItem(f.player.handle));
      assertFalse(restored.valid);
      assertEquals(1,f.held.getAmount());
      PersistentDataContainer source=f.held.getItemMeta().getPersistentDataContainer();
      assertEquals(stored.updatedAt(),source.get(BetterHorseKeys.GROWTH_UPDATED_AT,PersistentDataType.LONG));
      assertEquals(10000L,source.get(BetterHorseKeys.GROWTH_PROGRESS_MILLIS,PersistentDataType.LONG));
      assertEquals(Availability.DESPAWNED,HorseGrowthData.availability(source));
    }
  }
  @Test void cancelledFullInventoryDropRetainsMountAndItsEquipment() throws Exception {
    try(Fixture f=new Fixture()) {
      prepareApi(f); f.horse.values.put(BetterHorseKeys.GENDER,"male");
      AtomicInteger drops=new AtomicInteger();
      World original=f.world;
      World world=proxy(World.class,(target,method,args)-> {
        if(method.getName().equals("dropItem")) {
          drops.incrementAndGet();
          return proxy(Item.class,(item,im,ia)->im.getName().equals("isValid")?false:zero(im.getReturnType()));
        }
        return method.invoke(original,args);
      });
      field(Fixture.class,"world").set(f,world);
      PlayerInventory full=proxy(PlayerInventory.class,(target,method,args)->method.getName().equals("firstEmpty")?-1:zero(method.getReturnType()));
      Player player=proxy(Player.class,(target,method,args)->method.getName().equals("getInventory")?full:f.player.invoke(target,method,args));
      field(Actor.class,"handle").set(f.player,player);
      assertTrue(DespawnCommand.despawnHorseToItem(player));
      assertTrue(f.horse.valid);
      assertEquals(1,drops.get());
    }
  }
  @Test void fullInventorySuccessfulDropStillRemovesMountExactlyOnce() throws Exception {
    try(Fixture f=new Fixture()) {
      prepareApi(f); f.horse.values.put(BetterHorseKeys.GENDER,"male");
      AtomicInteger drops=new AtomicInteger();
      World original=f.world;
      World world=proxy(World.class,(target,method,args)-> {
        if(method.getName().equals("dropItem")) {
          drops.incrementAndGet();
          return proxy(Item.class,(item,im,ia)->switch(im.getName()) {
            case "isValid" -> true;
            case "getItemStack" -> args[1];
            default -> zero(im.getReturnType());
          });
        }
        return method.invoke(original,args);
      });
      field(Fixture.class,"world").set(f,world);
      PlayerInventory full=proxy(PlayerInventory.class,(target,method,args)->method.getName().equals("firstEmpty")?-1:zero(method.getReturnType()));
      Player player=proxy(Player.class,(target,method,args)->method.getName().equals("getInventory")?full:f.player.invoke(target,method,args));
      field(Actor.class,"handle").set(f.player,player);
      assertTrue(DespawnCommand.despawnHorseToItem(player));
      assertFalse(f.horse.valid);
      assertEquals(1,drops.get());
    }
  }
  @Test void transformedDropKeepsTheMountAndRollsBackTheWrongDelivery() throws Exception {
    try(Fixture f=new Fixture()) {
      prepareApi(f); f.horse.values.put(BetterHorseKeys.GENDER,"male");
      AtomicInteger removals=new AtomicInteger();
      World original=f.world;
      World world=proxy(World.class,(target,method,args)-> {
        if(method.getName().equals("dropItem")) {
          return proxy(Item.class,(item,im,ia)->switch(im.getName()) {
            case "isValid" -> true;
            case "getItemStack" -> new ItemStack(Material.DIAMOND);
            case "remove" -> {removals.incrementAndGet();yield null;}
            default -> zero(im.getReturnType());
          });
        }
        return method.invoke(original,args);
      });
      field(Fixture.class,"world").set(f,world);
      PlayerInventory full=proxy(PlayerInventory.class,(target,method,args)->method.getName().equals("firstEmpty")?-1:zero(method.getReturnType()));
      Player player=proxy(Player.class,(target,method,args)->method.getName().equals("getInventory")?full:f.player.invoke(target,method,args));
      field(Actor.class,"handle").set(f.player,player);
      assertTrue(DespawnCommand.despawnHorseToItem(player));
      assertTrue(f.horse.valid);
      assertEquals(1,removals.get());
    }
  }
  @Test void ordinaryInventoryDeliveryRemovesTheMountAndRetainsItsHorseItem() throws Exception {
    try(Fixture f=new Fixture()) {
      prepareApi(f); f.horse.values.put(BetterHorseKeys.GENDER,"male");
      assertTrue(DespawnCommand.despawnHorseToItem(f.player.handle));
      assertFalse(f.horse.valid);
      assertNotNull(f.held);
      assertTrue(BetterHorsesAPI.isHorseItem(f.held));
      assertEquals(1,f.held.getAmount());
    }
  }
  @Test void failedSourceRemovalRollsBackTheStagedInventoryItem() throws Exception {
    try(Fixture f=new Fixture()) {
      prepareApi(f); f.horse.values.put(BetterHorseKeys.GENDER,"male");
      Horse original=f.horse.handle;
      Horse retained=proxy(Horse.class,(target,method,args)->method.getName().equals("remove")?null:method.invoke(original,args));
      field(Actor.class,"handle").set(f.horse,retained);
      f.player.vehicle=retained;
      assertTrue(DespawnCommand.despawnHorseToItem(f.player.handle));
      assertTrue(f.horse.valid);
      assertNull(f.held);
    }
  }
  @Test void spawnCallbackMovingSourceRollsBackHorseWithoutConsumingOtherItems() throws Exception {
    try(Fixture f=new Fixture()) {
      prepareApi(f); f.held=horseItem(f);
      Actor<Horse> restored=f.actor(Horse.class); f.spawnResult=restored;
      ItemStack[] moved={null};
      hookEvent(event->{if(event instanceof BetterHorseSpawnEvent) {moved[0]=f.held.clone();f.held=new ItemStack(Material.DIAMOND,64);}});
      assertTrue(RespawnCommand.spawnHorseFromItem(f.player.handle));
      assertEquals(1,moved[0].getAmount());
      assertTrue(BetterHorsesAPI.isHorseItem(moved[0]));
      assertFalse(restored.valid);
      assertEquals(Material.DIAMOND,f.held.getType());
      assertEquals(64,f.held.getAmount());
    }
  }
  @Test void neuterCallbackChangingHandCannotOverwriteUnrelatedStack() throws Exception {
    try(Fixture f=new Fixture()) {
      prepareApi(f); f.held=horseItem(f);
      f.config.set("settings.horse-item","SADDLE");
      ItemStack replacement=new ItemStack(Material.DIAMOND,64);
      hookEvent(event->{if(event instanceof BetterHorseNeuterEvent) f.held=replacement;});
      assertTrue(HorseNeuterCommand.handle(f.player.handle));
      assertSame(replacement,f.held);
      assertEquals(64,f.held.getAmount());
    }
  }
  @Test void cancelledSpawnDoesNotConsumeSourceAndNormalSpawnDoes() throws Exception {
    try(Fixture f=new Fixture()) {
      prepareApi(f); f.held=horseItem(f);
      Actor<Horse> restored=f.actor(Horse.class); f.spawnResult=restored;
      hookEvent(event->{if(event instanceof BetterHorseSpawnEvent e)e.setCancelled(true);});
      assertTrue(RespawnCommand.spawnHorseFromItem(f.player.handle));
      assertFalse(restored.valid);assertEquals(1,f.held.getAmount());
      Actor<Horse> next=f.actor(Horse.class); f.spawnResult=next;
      hookEvent(event->{});
      assertTrue(RespawnCommand.spawnHorseFromItem(f.player.handle));
      assertTrue(next.valid);assertEquals(0,f.held.getAmount());
    }
  }
  @Test void explicitItemDenialBlocksSpawnButNormalAirClickStillWorks() throws Exception {
    try(Fixture f=new Fixture()) {
      prepareApi(f);f.config.set("settings.allow-rightclick-spawn",true);f.held=horseItem(f);
      Actor<Horse> restored=f.actor(Horse.class);f.spawnResult=restored;
      var denied=new org.bukkit.event.player.PlayerInteractEvent(f.player.handle,org.bukkit.event.block.Action.RIGHT_CLICK_AIR,f.held,null,org.bukkit.block.BlockFace.SELF,EquipmentSlot.HAND);
      denied.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
      new RightClickListener().onRightClick(denied);
      assertEquals(1,f.held.getAmount());assertTrue(f.events.isEmpty());
      var air=new org.bukkit.event.player.PlayerInteractEvent(f.player.handle,org.bukkit.event.block.Action.RIGHT_CLICK_AIR,f.held,null,org.bukkit.block.BlockFace.SELF,EquipmentSlot.HAND);
      assertTrue(air.isCancelled());
      assertEquals(org.bukkit.event.Event.Result.DEFAULT,air.useItemInHand());
      new RightClickListener().onRightClick(air);
      assertEquals(0,f.held.getAmount());assertTrue(restored.valid);
    }
  }
  @Test void selectedSlotChangesInvalidateTheCommitEvenForMatchingStacks() throws Exception {
    try(Fixture f=new Fixture()) {
      prepareApi(f);f.held=horseItem(f);
      AtomicInteger selected=new AtomicInteger();
      Player original=f.player.handle;
      PlayerInventory inventory=original.getInventory();
      PlayerInventory changing=proxy(PlayerInventory.class,(target,method,args)->method.getName().equals("getHeldItemSlot")?selected.get():method.invoke(inventory,args));
      Player player=proxy(Player.class,(target,method,args)->method.getName().equals("getInventory")?changing:method.invoke(original,args));
      HorseItemTransaction transaction=HorseItemTransaction.capture(f.plugin,player);
      assertNotNull(transaction);assertTrue(transaction.matches());
      selected.set(1);
      assertFalse(transaction.replace(new ItemStack(Material.DIAMOND)));
      assertEquals(Material.SADDLE,f.held.getType());
    }
  }
}
