package dev.mongocamp.server.service

import com.github.blemale.scaffeine.Scaffeine
import dev.mongocamp.server.model.MongoCampConfiguration
import scala.concurrent.duration._

private[service] case class CachedConfiguration(envValue: Option[String], configuration: MongoCampConfiguration)

/** The cache of the stored configurations. A trait for the companion object of [[ConfigurationRead]], so there is one cache with one lock. */
private[service] trait ConfigurationCache {

  /** So long another instance can use the former value of a changed configuration. */
  private[service] val CacheDuration = 15.seconds

  private[service] val configCache = Scaffeine().recordStats().expireAfterWrite(CacheDuration).build[String, CachedConfiguration]()

  private var generation = 0L

  private[service] def cacheGeneration: Long = synchronized(generation)

  private[service] def invalidate(key: String): Unit = synchronized {
    generation += 1
    configCache.invalidate(key)
  }

  // a value that was read before a change must not get into the cache after it
  private[service] def cacheUnlessChanged(readAt: Long, configurations: List[CachedConfiguration]): Unit = synchronized {
    if (readAt == generation)
      configurations.foreach(
        cached => configCache.put(cached.configuration.key, cached)
      )
  }

}
