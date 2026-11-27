package io.jenkins.plugins.jobqueueview;

import hudson.Extension;
import hudson.model.Item;
import hudson.model.View;
import hudson.model.ViewGroup;
import hudson.model.listeners.ItemListener;
import hudson.security.ACL;
import hudson.security.ACLContext;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;
import jenkins.branch.MultiBranchProject;
import jenkins.model.Jenkins;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/** Keeps {@link JobQueueView#getMultibranchProject()} valid when the project is renamed or moved. */
@Extension
@Restricted(NoExternalUse.class)
public final class MultibranchRenameListener extends ItemListener {

    private static final Logger LOGGER = Logger.getLogger(MultibranchRenameListener.class.getName());

    @Override
    public void onLocationChanged(Item item, String oldFullName, String newFullName) {
        if (!(item instanceof MultiBranchProject)) {
            return;
        }
        // as SYSTEM: views in folders the renaming user cannot read must be updated as well
        try (ACLContext ignored = ACL.as2(ACL.SYSTEM2)) {
            updateViews(oldFullName, newFullName);
        }
    }

    private static void updateViews(String oldFullName, String newFullName) {
        for (JobQueueView view : allViews()) {
            if (oldFullName.equals(view.getMultibranchProject())) {
                view.setMultibranchProject(newFullName);
                try {
                    view.save();
                } catch (IOException e) {
                    LOGGER.log(Level.WARNING, "Could not save view " + view.getViewName(), e);
                }
            }
        }
    }

    /** Views of Jenkins itself and of all folders. */
    private static List<JobQueueView> allViews() {
        List<ViewGroup> groups = new ArrayList<>();
        groups.add(Jenkins.get());
        for (Item i : Jenkins.get().allItems()) {
            if (i instanceof ViewGroup) {
                groups.add((ViewGroup) i);
            }
        }
        List<JobQueueView> result = new ArrayList<>();
        for (ViewGroup group : groups) {
            for (View v : group.getViews()) {
                if (v instanceof JobQueueView) {
                    result.add((JobQueueView) v);
                }
            }
        }
        return result;
    }
}
