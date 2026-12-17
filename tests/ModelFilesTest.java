package jp.localvoice.demo;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

public final class ModelFilesTest {
    private static void require(boolean truth){
        if(!truth)throw new AssertionError();
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("model-files-test");
        File dir=root.toFile();
        Path legacy=root.resolve(ModelFiles.LEGACY);
        Path small=root.resolve(ModelFiles.named(ModelFiles.SMALL));
        Path large=root.resolve(ModelFiles.named(ModelFiles.LARGE));
        try {
            require(ModelFiles.resolve(dir,ModelFiles.LARGE,0)==null);
            Files.write(legacy,new byte[]{1});
            Files.write(small,new byte[]{1});
            // Xperia upgrade: qwen.gguf holds 4B; its neighbor holds 1.7B.
            require(ModelFiles.startup(dir,"../not-a-model").equals(ModelFiles.LEGACY));
            require(ModelFiles.resolve(dir,ModelFiles.LARGE,0)==null);
            require(ModelFiles.resolve(dir,ModelFiles.LARGE,ModelFiles.LARGE).equals(ModelFiles.LEGACY));
            require(ModelFiles.resolve(dir,ModelFiles.SMALL,ModelFiles.LARGE).equals(small.getFileName().toString()));
            Files.write(large,new byte[]{1});
            require(ModelFiles.resolve(dir,ModelFiles.LARGE,ModelFiles.LARGE).equals(large.getFileName().toString()));
            require(ModelFiles.startup(dir,large.getFileName().toString()).equals(large.getFileName().toString()));
            Files.delete(legacy);
            require(ModelFiles.startup(dir,ModelFiles.LEGACY).equals(small.getFileName().toString()));
            Files.delete(small);
            require(ModelFiles.startup(dir,ModelFiles.LEGACY).equals(large.getFileName().toString()));
        } finally {
            Files.deleteIfExists(large);
            Files.deleteIfExists(small);
            Files.deleteIfExists(legacy);
            Files.deleteIfExists(root);
        }
        System.out.println("Installed model selection and Xperia layout OK");
    }
}
