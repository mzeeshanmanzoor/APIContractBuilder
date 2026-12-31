package com.contractbuilder.service;

import com.contractbuilder.core.LocalFolders;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.swing.*;
import java.awt.*;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Directory chooser on the machine running this local-only application.
 * No command shell, file upload, browser fakepath or remote desktop access.
 */
@Service
public class DesktopFolderPicker {
    public record Choice(String status,String path,String message) {}
    private final boolean enabled;
    private final String allowedRoot;
    private final AtomicBoolean active=new AtomicBoolean();
    public DesktopFolderPicker(@Value("$"+"{builder.local.browse-enabled:true}") boolean enabled,
                               @Value("$"+"{builder.allowed-root:}") String allowedRoot) {
        this.enabled=enabled;this.allowedRoot=allowedRoot;
    }
    public boolean enabled(){return enabled;}

    public Choice choose(String suggestedPath) {
        if(!enabled)return unavailable("Desktop folder selection is disabled. Enter the project path manually.");
        if(GraphicsEnvironment.isHeadless())return unavailable("No graphical desktop is available on the builder host. Enter the local directory manually.");
        if(!active.compareAndSet(false,true))return new Choice("BUSY",null,"A folder chooser is already open. Close it first.");
        CompletableFuture<Choice> result=new CompletableFuture<>();
        AtomicReference<JDialog> dialogRef=new AtomicReference<>();
        try {
            SwingUtilities.invokeLater(()->{
                try {
                    if(result.isDone())return;
                    try{UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());}
                    catch(Exception ignored){}
                    JFileChooser chooser=new JFileChooser(initialDirectory(suggestedPath)){
                        @Override protected JDialog createDialog(Component parent)throws HeadlessException {
                            JDialog dialog=super.createDialog(parent);
                            dialog.setTitle("Select a local Spring Boot project");
                            try{dialog.setAlwaysOnTop(true);}catch(SecurityException ignored){}
                            dialogRef.set(dialog);
                            if(result.isDone())SwingUtilities.invokeLater(dialog::dispose);
                            return dialog;
                        }
                    };
                    chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
                    chooser.setMultiSelectionEnabled(false);
                    chooser.setAcceptAllFileFilterUsed(false);
                    chooser.setApproveButtonText("Select folder");
                    if(result.isDone())return;
                    int action=chooser.showOpenDialog(null);
                    if(action!=JFileChooser.APPROVE_OPTION||chooser.getSelectedFile()==null)
                        result.complete(new Choice("CANCELLED",null,"Folder selection cancelled."));
                    else {
                        Path selected=LocalFolders.canonicalDirectory(chooser.getSelectedFile().getAbsolutePath(),allowedRoot);
                        result.complete(new Choice("SELECTED",selected.toString(),"Project folder selected."));
                    }
                }catch(IllegalArgumentException|IOException e) {
                    result.complete(new Choice("REJECTED",null,"Selected folder is inaccessible or outside the allowed scan root."));
                }catch(RuntimeException|AWTError e){
                    result.complete(unavailable("Desktop folder chooser could not open. Enter the path manually."));
                }finally {
                    JDialog dialog=dialogRef.getAndSet(null);
                    if(dialog!=null)dialog.dispose();
                    active.set(false);
                }
            });
        }catch(RuntimeException|AWTError e) {
            active.set(false);return unavailable("A graphical desktop is unavailable. Enter the path manually.");
        }
        try{return result.get(180,TimeUnit.SECONDS);}
        catch(TimeoutException e) {
            Choice choice=new Choice("CANCELLED",null,"Folder selection timed out. Select Browse folder again or enter a path.");
            result.complete(choice);closeDialog(dialogRef);return choice;
        }catch(InterruptedException e) {
            Thread.currentThread().interrupt();result.complete(new Choice("CANCELLED",null,"Folder selection interrupted."));closeDialog(dialogRef);
            return new Choice("CANCELLED",null,"Folder selection interrupted.");
        }catch(ExecutionException e){return unavailable("Folder selection failed. Enter the path manually.");}
    }
    private File initialDirectory(String suggested) {
        if(suggested!=null&&!suggested.isBlank())try {
            return LocalFolders.canonicalDirectory(suggested,allowedRoot).toFile();
        }catch(IOException|IllegalArgumentException ignored){}
        if(!allowedRoot.isBlank())try{return LocalFolders.canonicalDirectory(allowedRoot,allowedRoot).toFile();}
        catch(IOException|IllegalArgumentException ignored){}
        return null;
    }
    private static void closeDialog(AtomicReference<JDialog> reference) {
        try{SwingUtilities.invokeLater(()->{JDialog dialog=reference.get();if(dialog!=null)dialog.dispose();});}
        catch(RuntimeException|AWTError ignored){}
    }
    private static Choice unavailable(String message){return new Choice("UNAVAILABLE",null,message);}
}
