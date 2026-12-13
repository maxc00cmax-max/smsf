package com.example.data

/**
 * Whether the admin login screen shows the server address field at all.
 *
 * The pilot build carries a baked backend address, so the field and its save button are clutter: the
 * address fills itself and there is nothing for the shop owner to do with either. They are shown only
 * on a build that has no baked address, which is a developer build or a phone someone has repointed
 * by hand. The underlying behaviour does not change: a baked address still counts as configured, and
 * a saved override still wins over it.
 */
object AdminServerAddressPolicy {
    fun showServerField(bakedUrl: String): Boolean =
        !SecurityRepository.isSafePublicHttpsBaseUrl(bakedUrl)
}
