package dev.mongocamp.server.model.auth

import dev.mongocamp.server.model.BucketInformation.BucketCollectionSuffix
import dev.mongocamp.server.model.ModelConstants
import dev.mongocamp.server.service.CollectionNameService

/** The rights that a list of roles gives, without any further access to the database. */
case class UserPermissions(isAdmin: Boolean, grants: List[Grant]) {

  lazy val collectionGrants: List[Grant] =
    grants.filter(_.grantType.equalsIgnoreCase(ModelConstants.grantTypeCollection)) ++ grants
      .filter(_.grantType.equalsIgnoreCase(ModelConstants.grantTypeBucketMeta))
      .map(
        grant => grant.copy(name = s"${grant.name}$BucketCollectionSuffix")
      )

  def bucketGrants: List[Grant] =
    grants.filter(
      grant => grant.grantType.equalsIgnoreCase(ModelConstants.grantTypeBucketMeta) || grant.grantType.equalsIgnoreCase(ModelConstants.grantTypeBucket)
    )

  private def hasCollectionGrant(collection: String, right: Grant => Boolean): Boolean = {
    isAdmin || collectionGrants.exists(
      collectionGrant => {
        val grantName         = collectionGrant.name
        val isCollectionGrant = grantName == collection || // MongoDB distinguishes upper and lower case
          // who can write the roles or users is an admin, so these collections need a grant with their name
          (grantName.equalsIgnoreCase(AuthorizedCollectionRequest.all) && !CollectionNameService.needsOwnGrant(collection))
        // a bucket meta grant for all buckets ("*.files") covers every bucket meta collection
        val isBucketMetaGrant =
          grantName.equalsIgnoreCase(s"${AuthorizedCollectionRequest.all}$BucketCollectionSuffix") && collection.endsWith(BucketCollectionSuffix)
        (isCollectionGrant || isBucketMetaGrant) && right(collectionGrant)
      }
    )
  }

  def hasBucketGrant(bucket: String, right: Grant => Boolean): Boolean =
    isAdmin || bucketGrants.exists(
      grant => (grant.name == bucket || grant.name.equalsIgnoreCase(AuthorizedCollectionRequest.all)) && right(grant)
    )

  def canRead(collection: String): Boolean = hasCollectionGrant(collection, _.read)

  def canWrite(collection: String): Boolean = hasCollectionGrant(collection, _.write)

  def canAdministrate(collection: String): Boolean = hasCollectionGrant(collection, _.administrate)

  def permissionsFor(collection: String): CollectionPermission =
    CollectionPermission(collection, canRead(collection), canWrite(collection), canAdministrate(collection))

  def permissionsFor(collections: List[String]): List[CollectionPermission] =
    collections
      .map(permissionsFor)
      .filter(
        p => p.read || p.write || p.administrate
      )

}

object UserPermissions {

  def apply(roles: List[Role]): UserPermissions = {
    val grants = roles
      .flatMap(_.collectionGrants)
      .groupBy[(String, String)](
        grant => (grant.name, grant.grantType)
      )
      .map(
        roleGroup => Grant(roleGroup._1._1, roleGroup._2.exists(_.read), roleGroup._2.exists(_.write), roleGroup._2.exists(_.administrate), roleGroup._1._2)
      )
      .toList
    UserPermissions(roles.exists(_.isAdmin), grants)
  }

}
