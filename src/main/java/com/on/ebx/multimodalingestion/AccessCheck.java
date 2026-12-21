package com.on.ebx.multimodalingestion;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import com.fasterxml.jackson.databind.JsonNode;
import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationHome;
import com.orchestranetworks.instance.Repository;
import com.orchestranetworks.service.Profile;
import com.orchestranetworks.service.Role;
import com.orchestranetworks.service.SessionPermissions;
import com.orchestranetworks.service.UserReference;
import com.orchestranetworks.service.directory.DirectoryHandler;

/**
 * Finds the perspective's profiles that cannot open the module's dataspace or dataset yet.
 *
 * <p>On ON EBX a profile with no permission rule on a dataset does not see it (only its owner and administrators do), and
 * dataset rules have no public Java API. So the module does not write them: an administrator adds them once in the
 * dataset's Actions › Permissions, and this check, made with the public {@link Repository#createSessionPermissionsForUser}
 * on a few users of each profile, says which profiles still need one. The result is logged at start and shown to
 * administrators on the Home page.
 */
final class AccessCheck
{
	/** Users checked per role: enough to see a missing rule, few enough for a large directory. */
	private static final int USERS_PER_ROLE = 5;

	private static final long KEEP_MILLIS = 60_000L;

	private static volatile List<String> lastResult = Collections.emptyList();

	private static volatile long lastCheck;

	private AccessCheck()
	{
	}

	/** The profiles that should use the perspective, as configured in the perspective resource (format of {@link Profile#format()}). */
	static List<Profile> perspectiveProfiles()
	{
		final List<Profile> profiles = new ArrayList<>();
		try (InputStream in = PerspectiveInstaller.class.getResourceAsStream(PerspectiveInstaller.RESOURCE))
		{
			if (in == null)
			{
				return profiles;
			}
			for (final JsonNode p : Extraction.MAPPER.readTree(in).path("allowedProfiles"))
			{
				final String text = p.asText("").trim();
				if (!text.isEmpty())
				{
					profiles.add(Profile.parse(text));
				}
			}
		}
		catch (final Exception ex)
		{
			// an unreadable resource leaves the list empty: nothing to check
			profiles.clear();
		}
		return profiles;
	}

	/**
	 * One line per profile that cannot open the dataspace or the dataset, with the access it should get, for example
	 * "Data steward: dataset (read-write)". Empty when every profile can open both. Kept for a minute.
	 */
	static List<String> missing(final Repository pRepository)
	{
		final long now = System.currentTimeMillis();
		if (now - AccessCheck.lastCheck < AccessCheck.KEEP_MILLIS)
		{
			return AccessCheck.lastResult;
		}
		final List<String> result = AccessCheck.compute(pRepository);
		AccessCheck.lastResult = Collections.unmodifiableList(result);
		AccessCheck.lastCheck = now;
		return AccessCheck.lastResult;
	}

	/** Forgets the last result, so that the next check reads the permissions again. */
	static void forget()
	{
		AccessCheck.lastCheck = 0L;
	}

	private static List<String> compute(final Repository pRepository)
	{
		final List<String> result = new ArrayList<>();
		final Adaptation dataset = IngestionPaths.dataset(pRepository);
		if (dataset == null)
		{
			return result;
		}
		final AdaptationHome home = dataset.getHome();
		final DirectoryHandler directory = DirectoryHandler.getInstance(pRepository);
		for (final Profile profile : AccessCheck.perspectiveProfiles())
		{
			if (profile.isBuiltInAdministrator() || !directory.isProfileDefined(profile))
			{
				continue;
			}
			boolean noDataspace = false;
			boolean noDataset = false;
			for (final UserReference user : AccessCheck.sampleUsers(directory, profile))
			{
				final SessionPermissions permissions = pRepository.createSessionPermissionsForUser(user);
				noDataspace |= permissions.getHomeAccessPermission(home).isHidden();
				noDataset |= permissions.getAdaptationAccessPermission(dataset).isHidden();
			}
			if (noDataspace || noDataset)
			{
				final String access = AccessCheck.writes(profile) ? "read-write" : "read-only";
				result.add(directory.displayProfile(profile, Locale.ENGLISH) + ": " + (noDataspace ? "dataspace and " : "") + "dataset (" + access + ")");
			}
		}
		return result;
	}

	private static List<UserReference> sampleUsers(final DirectoryHandler pDirectory, final Profile pProfile)
	{
		if (pProfile.isUserReference())
		{
			return Collections.singletonList((UserReference) pProfile);
		}
		if (!pProfile.isSpecificRole())
		{
			return Collections.emptyList();
		}
		final List<UserReference> users = pDirectory.getUsersInRole((Role) pProfile);
		return users.size() > AccessCheck.USERS_PER_ROLE ? users.subList(0, AccessCheck.USERS_PER_ROLE) : users;
	}

	/** Stewards get read-write on the dataset; other profiles read-only (the module itself writes their uploads). */
	static boolean writes(final Profile pProfile)
	{
		return pProfile.isSpecificRole() && IngestionAccess.stewardRoles().contains(((Role) pProfile).getRoleName());
	}
}
