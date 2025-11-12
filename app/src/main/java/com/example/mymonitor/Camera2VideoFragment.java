package com.example.mymonitor;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.app.DialogFragment;
import android.app.Fragment;
import android.content.Context;
import android.content.DialogInterface;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ImageFormat;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.SurfaceTexture;
import android.graphics.YuvImage;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CameraMetadata;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.media.MediaRecorder;
import android.os.AsyncTask;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import androidx.annotation.NonNull;
//import android.support.annotation.NonNull;
import androidx.annotation.RequiresApi;
import androidx.legacy.app.FragmentCompat;
//import android.support.v13.app.FragmentCompat;
import androidx.legacy.app.ActivityCompat;
//import android.support.v4.app.ActivityCompat;
import android.os.Looper;
import android.renderscript.Allocation;
import android.renderscript.Element;
import android.renderscript.RenderScript;
import android.renderscript.ScriptIntrinsicYuvToRGB;
import android.renderscript.Type;
import android.util.Log;
import android.util.Size;
import android.util.SparseIntArray;
import android.view.LayoutInflater;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.Toast;

import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import android.util.Base64;

public class Camera2VideoFragment extends Fragment
        implements View.OnClickListener, FragmentCompat.OnRequestPermissionsResultCallback {

    private static final int SENSOR_ORIENTATION_DEFAULT_DEGREES = 90;
    private static final int SENSOR_ORIENTATION_INVERSE_DEGREES = 270;
    private static final SparseIntArray DEFAULT_ORIENTATIONS = new SparseIntArray();
    private static final SparseIntArray INVERSE_ORIENTATIONS = new SparseIntArray();

    private static final String TAG = "Camera2VideoFragment";
    private static final int REQUEST_VIDEO_PERMISSIONS = 1;
    private static final String FRAGMENT_DIALOG = "dialog";

    private static final String[] VIDEO_PERMISSIONS = {
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO,
    };

    static {
        DEFAULT_ORIENTATIONS.append(Surface.ROTATION_0, 90);
        DEFAULT_ORIENTATIONS.append(Surface.ROTATION_90, 0);
        DEFAULT_ORIENTATIONS.append(Surface.ROTATION_180, 270);
        DEFAULT_ORIENTATIONS.append(Surface.ROTATION_270, 180);
    }

    static {
        INVERSE_ORIENTATIONS.append(Surface.ROTATION_0, 270);
        INVERSE_ORIENTATIONS.append(Surface.ROTATION_90, 180);
        INVERSE_ORIENTATIONS.append(Surface.ROTATION_180, 90);
        INVERSE_ORIENTATIONS.append(Surface.ROTATION_270, 0);
    }
    LinkedBlockingQueue<byte[]>  dataQueue= new LinkedBlockingQueue<>(2);
    //LinkedBlockingQueue<Bitmap>  bitmapQueue= new LinkedBlockingQueue<>(50);
    List<Socket> socketList = new ArrayList<>();
    Thread broadcast = new Thread(()->{
        while (true) {
            byte[] b1 = null;
            try {
                System.out.println("pre-PROCESSING BITMAP NOW");
                b1 = dataQueue.take();
                System.out.println("PROCESSING BITMAP NOW "+b1.length);
            } catch (InterruptedException e) {
                //throw new RuntimeException(e);
                //System.out.println("Error occured Interrupted Exception");
            }
            for (Socket s : socketList) {
                if (s != null) {
                    try (BufferedOutputStream out = new BufferedOutputStream(s.getOutputStream())) {
                        out.write(b1);
                        out.flush();

                    } catch (Exception e) {
                        //System.out.println("Error occured writing to socket");
                    }
                }
            }
            b1 = null;

        }
    });
    Thread conn = new Thread(
        ()-> {
            try {
                MainActivity.serverSocket = new ServerSocket(MainActivity.PORT_NUMBER);

                while (true) {
                    Socket socket = MainActivity.serverSocket.accept();
                    final OutputStream os = socket.getOutputStream();
                    new Thread(()->{
                        while (true) {
                            byte[] b1 = null;
                            try {
                                System.out.println("pre-PROCESSING BITMAP NOW");

                                b1 = dataQueue.take();

                                System.out.println("PROCESSING BITMAP NOW");
                            } catch (InterruptedException e) {
                                //throw new RuntimeException(e);
                                System.out.println("Error occured Interrupted Exception");
                            }

                            try {
                                System.out.println("sizzzeeee "+b1.length);
                                os.write(b1);
                                os.flush();

                            } catch (Exception e) {
                                //System.out.println("Error occured writing to socket");
                                System.out.println("SOCKET HAS BEEN CLOSED "); break;
                            }


                            b1 = null;

                        }
                    }).start();
                }
            } catch (Exception e) {
                //Log.e(TAG, e.getMessage());
            }
        });

    /**
     * An {@link AutoFitTextureView} for camera preview.
     */
    private AutoFitTextureView mTextureView;

    /**
     * Button to record video
     */
    private Button mButtonVideo;

    /**
     * A reference to the opened {@link android.hardware.camera2.CameraDevice}.
     */
    private CameraDevice mCameraDevice;

    /**
     * A reference to the current {@link android.hardware.camera2.CameraCaptureSession} for
     * preview.
     */
    private CameraCaptureSession mPreviewSession;

    /**
     * {@link TextureView.SurfaceTextureListener} handles several lifecycle events on a
     * {@link TextureView}.
     */
    private TextureView.SurfaceTextureListener mSurfaceTextureListener
            = new TextureView.SurfaceTextureListener() {

        @RequiresApi(api = Build.VERSION_CODES.M)
        @Override
        public void onSurfaceTextureAvailable(SurfaceTexture surfaceTexture,
                                              int width, int height) {
            System.out.println("surface texture available");
            openCamera(/*width*/0, /*height*/0);
            initializeImageReader( /*width*/ mPreviewSize.getWidth(), /*height*/ mPreviewSize.getHeight());
            mTextureView.setVisibility(View.GONE);

        }

        @Override
        public void onSurfaceTextureSizeChanged(SurfaceTexture surfaceTexture,
                                                int width, int height) {
            configureTransform(width, height);
        }

        @Override
        public boolean onSurfaceTextureDestroyed(SurfaceTexture surfaceTexture) {
            return true;
        }

        @Override
        public void onSurfaceTextureUpdated(SurfaceTexture surfaceTexture) {
        }

    };

    /**
     * The {@link android.util.Size} of camera preview.
     */
    private Size mPreviewSize;

    /**
     * The {@link android.util.Size} of video recording.
     */
    private Size mVideoSize;

    /**
     * MediaRecorder
     */
    private MediaRecorder mMediaRecorder;

    /**
     * Whether the app is recording video now
     */
    private boolean mIsRecordingVideo;

    /**
     * An additional thread for running tasks that shouldn't block the UI.
     */
    private HandlerThread mBackgroundThread;

    /**
     * A {@link Handler} for running tasks in the background.
     */
    private Handler mBackgroundHandler;

    /**
     * A {@link Semaphore} to prevent the app from exiting before closing the camera.
     */
    private Semaphore mCameraOpenCloseLock = new Semaphore(1);

    /**
     * {@link CameraDevice.StateCallback} is called when {@link CameraDevice} changes its status.
     */
    private ImageView imageView;
    private ImageReader imageReader;
    private CameraDevice.StateCallback mStateCallback = new CameraDevice.StateCallback() {

        @Override
        public void onOpened(@NonNull CameraDevice cameraDevice) {
            mCameraDevice = cameraDevice;
            startPreview();
            mCameraOpenCloseLock.release();
            if (null != mTextureView) {
                configureTransform(mTextureView.getWidth(), mTextureView.getHeight());
            }
        }

        @Override
        public void onDisconnected(@NonNull CameraDevice cameraDevice) {
            mCameraOpenCloseLock.release();
            cameraDevice.close();
            mCameraDevice = null;
        }

        @Override
        public void onError(@NonNull CameraDevice cameraDevice, int error) {
            mCameraOpenCloseLock.release();
            cameraDevice.close();
            mCameraDevice = null;
            Activity activity = getActivity();
            if (null != activity) {
                activity.finish();
            }
        }

    };

    private Integer mSensorOrientation;
    private String mNextVideoAbsolutePath;
    private CaptureRequest.Builder mPreviewBuilder;

    public static Camera2VideoFragment newInstance() {
        return new Camera2VideoFragment();
    }

    /**
     * In this sample, we choose a video size with 3x4 aspect ratio. Also, we don't use sizes
     * larger than 1080p, since MediaRecorder cannot handle such a high-resolution video.
     *
     * @param choices The list of available sizes
     * @return The video size
     */
    private static Size chooseVideoSize(Size[] choices) {
        for (Size size : choices) {
            if (size.getWidth() == size.getHeight() * 4 / 3 && size.getWidth() <= 1080) {
                return size;
            }
        }
        Log.e(TAG, "Couldn't find any suitable video size");
        return choices[choices.length - 1];
    }

    /**
     * Given {@code choices} of {@code Size}s supported by a camera, chooses the smallest one whose
     * width and height are at least as large as the respective requested values, and whose aspect
     * ratio matches with the specified value.
     *
     * @param choices     The list of sizes that the camera supports for the intended output class
     * @param width       The minimum desired width
     * @param height      The minimum desired height
     * @param aspectRatio The aspect ratio
     * @return The optimal {@code Size}, or an arbitrary one if none were big enough
     */
    private static Size chooseOptimalSize(Size[] choices, int width, int height, Size aspectRatio) {
        // Collect the supported resolutions that are at least as big as the preview Surface
        List<Size> bigEnough = new ArrayList<>();
        int w = aspectRatio.getWidth();
        int h = aspectRatio.getHeight();
        for (Size option : choices) {
            if (option.getHeight() == option.getWidth() * h / w &&
                    option.getWidth() >= width && option.getHeight() >= height) {
                System.out.println("Size width "+option.getWidth()+" Height "+option.getHeight());
                bigEnough.add(option);
            }
        }
        //System.exit(0);
        // Pick the smallest of those, assuming we found any
        if (bigEnough.size() > 0) {
            return Collections.min(bigEnough, new CompareSizesByArea());
        } else {
            Log.e(TAG, "Couldn't find any suitable preview size");
            return choices[0];
        }
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_camera2_video, container, false);
    }
    static final int imagePreviewWidth = 720;
    static final int imagePreviewHeight = 540;
    @RequiresApi(api = Build.VERSION_CODES.M)
    @Override
    public void onViewCreated(final View view, Bundle savedInstanceState) {
        mTextureView = (AutoFitTextureView) view.findViewById(R.id.texture);

        mButtonVideo = (Button) view.findViewById(R.id.video);
        mButtonVideo.setOnClickListener(this);

        view.findViewById(R.id.info).setOnClickListener(this);
        conn.start();
        imageView = (ImageView) view.findViewById(R.id.imageDisplay);



        Runnable updateThread = ()->{
            Socket socket = null;
            InputStream in = null;
            BufferedReader br = null;

            while (true) {
                try {
                    /*
                    if (socket ==null || socket.isClosed()){

                        try {
                            socket = new Socket("10.12.162.165",30000);
                            in = socket.getInputStream();
                            br = new BufferedReader(new InputStreamReader(in));
                            Log.e("plol","just connected socket");

                        } catch (IOException e) {

                            Thread.sleep(5000);
                            continue;
                            //throw new RuntimeException(e);

                        }
                    }
                    //InputStream in = new java.net.URL("https://upload.wikimedia.org/wikipedia/commons/thumb/5/5b/HTTP_logo.svg/250px-HTTP_logo.svg.png").openStream();

                    Log.i("dtdtdtdtdtttt","about to read data");
                    byte[] byteArray = new byte[587504]; // Define an appropriate buffer size
                    int bytesRead;

                    try {
                        in.read(byteArray,0,byteArray.length);


                        // Process receivedData
                    } catch (IOException e) {
                        byteArray = null;
                        continue;
                    }
                    Log.w("fnfnfnfnfnf","finished reading data "+byteArray.length);
                    */

                    byte[] byteArray  = dataQueue.take();

                    RenderScript rs = RenderScript.create(getContext());
                    ScriptIntrinsicYuvToRGB yuvToRgbScript = ScriptIntrinsicYuvToRGB.create(rs, Element.U8_4(rs));

                    Type.Builder yuvTypeBuilder = new Type.Builder(rs, Element.U8(rs))
                            .setX(imagePreviewWidth * imagePreviewHeight * 3 / 2); // NV21 size
                    Allocation inAllocation = Allocation.createTyped(rs, yuvTypeBuilder.create(), Allocation.USAGE_SCRIPT);

                    Type.Builder rgbTypeBuilder = new Type.Builder(rs, Element.RGBA_8888(rs))
                            .setX(imagePreviewWidth)
                            .setY(imagePreviewHeight);
                    Allocation outAllocation = Allocation.createTyped(rs, rgbTypeBuilder.create(), Allocation.USAGE_SCRIPT);

                    inAllocation.copyFrom(byteArray);
                    yuvToRgbScript.setInput(inAllocation);
                    yuvToRgbScript.forEach(outAllocation);

                    Bitmap rgbBitmap = Bitmap.createBitmap(imagePreviewWidth, imagePreviewHeight, Bitmap.Config.ARGB_8888);
                    outAllocation.copyTo(rgbBitmap);

                    rs.destroy();

                    /*Matrix matrix = new Matrix();
                    matrix.postRotate(90); // Rotates by 90 degrees clockwise

                    Bitmap bitmap = Bitmap.createBitmap(rgbBitmap, 0, 0, rgbBitmap.getWidth(), rgbBitmap.getHeight(), matrix, true);
                    */

                    Bitmap bitmap = rgbBitmap;
                    if(bitmap == null){
                        Log.i("drdrdrdrdr"+byteArray.length,"Bitmap is null "+byteArray.length);
                        continue;
                    }
                    //bitmapQueue.offer(bitmap);

                    getActivity().runOnUiThread(() -> imageView.setImageBitmap(bitmap));
                    Log.i("bollalal", "added bitmap to queue "+byteArray.length);
                    Thread.sleep(50);

                } catch (Exception e) {
                    e.printStackTrace();
                }

            }
        };/*.start()*/;

        new Thread(()->{
            Socket socket = null;
            InputStream in = null;
            BufferedReader br = null;
            while (true) {
                try {
                    if (socket ==null || socket.isClosed()){

                        try {
                            socket = new Socket("10.227.0.165",30000);
                            in = socket.getInputStream();
                            br = new BufferedReader(new InputStreamReader(in));
                            Log.e("plol","just connected socket");

                        } catch (IOException e) {

                            Thread.sleep(5000);
                            continue;
                            //throw new RuntimeException(e);

                        }
                    }
                    //InputStream in = new java.net.URL("https://upload.wikimedia.org/wikipedia/commons/thumb/5/5b/HTTP_logo.svg/250px-HTTP_logo.svg.png").openStream();

                    Log.i("dtdtdtdtdtttt","about to read data");
                    byte[] byteArray = new byte[587504]; // Define an appropriate buffer size
                    int bytesRead;

                    try {
                        in.read(byteArray,0,byteArray.length);


                        // Process receivedData
                    } catch (IOException e) {
                        byteArray = null;
                        continue;
                    }
                    Log.w("fnfnfnfnfnf","finished reading data "+byteArray.length);


                    RenderScript rs = RenderScript.create(getContext());
                    ScriptIntrinsicYuvToRGB yuvToRgbScript = ScriptIntrinsicYuvToRGB.create(rs, Element.U8_4(rs));

                    Type.Builder yuvTypeBuilder = new Type.Builder(rs, Element.U8(rs))
                            .setX(imagePreviewWidth * imagePreviewHeight * 3 / 2); // NV21 size
                    Allocation inAllocation = Allocation.createTyped(rs, yuvTypeBuilder.create(), Allocation.USAGE_SCRIPT);

                    Type.Builder rgbTypeBuilder = new Type.Builder(rs, Element.RGBA_8888(rs))
                            .setX(imagePreviewWidth)
                            .setY(imagePreviewHeight);
                    Allocation outAllocation = Allocation.createTyped(rs, rgbTypeBuilder.create(), Allocation.USAGE_SCRIPT);

                    inAllocation.copyFrom(byteArray);
                    yuvToRgbScript.setInput(inAllocation);
                    yuvToRgbScript.forEach(outAllocation);

                    Bitmap rgbBitmap = Bitmap.createBitmap(imagePreviewWidth, imagePreviewHeight, Bitmap.Config.ARGB_8888);
                    outAllocation.copyTo(rgbBitmap);

                    rs.destroy();

                    Bitmap bitmap = rgbBitmap;
                    if(bitmap == null){
                        Log.i("drdrdrdrdr"+byteArray.length,"Bitmap is null "+byteArray.length);
                        continue;
                    }
                    //dataQueue.add(bitmap);
                    getActivity().runOnUiThread(() -> imageView.setImageBitmap(bitmap));

                    byteArray = null;
                    Log.i("bollalal", "added bitmap to queue");
                    //Thread.sleep(50);
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
        })/*.start()*/;

        //new Thread(updateThread).start();
        //broadcast.start();
    }

    @RequiresApi(api = Build.VERSION_CODES.M)
    @Override
    public void onResume() {
        super.onResume();
        System.out.println("on resume called");
        startBackgroundThread();
        if (mTextureView.isAvailable()) {
            //System.out.println("open camera NOOOOOOOOOWWWWW");
            openCamera(/*mTextureView.getWidth() */0, /*mTextureView.getHeight()*/ 0);
            initializeImageReader(/*mTextureView*/mPreviewSize.getWidth(),/*mTextureView*/mPreviewSize.getHeight());
            //mTextureView.setVisibility(View.GONE);

        } else {
            mTextureView.setSurfaceTextureListener(mSurfaceTextureListener);
        }

        new Thread(()->{
            {
                Canvas canvas;
                Socket socket = null;
                InputStream in = null;
                BufferedReader br = null;
                Log.i("Drawing Thread", "Drawingthread is RUNNING");
                while (true) {
                    canvas = null;

                    try {
                        if (socket ==null || socket.isClosed()){

                            try {
                                socket = new Socket("10.227.0.165",30000);
                                in = socket.getInputStream();
                                br = new BufferedReader(new InputStreamReader(in));
                                Log.e("plol","just connected socket");

                            } catch (IOException e) {

                                Thread.sleep(5000);
                                continue;
                                //throw new RuntimeException(e);

                            }
                        }
                        //InputStream in = new java.net.URL("https://upload.wikimedia.org/wikipedia/commons/thumb/5/5b/HTTP_logo.svg/250px-HTTP_logo.svg.png").openStream();

                        Log.i("dtdtdtdtdtttt","about to read data");
                        byte[] byteArray = new byte[587504]; // Define an appropriate buffer size

                        try {
                            /*while (foundRead!=4  && (in.read(bb,0,bb.length))!=-1 ){
                                for (byte cd : bb){
                                    if (foundRead== 4) {byteArray[bytesRead] = cd; bytesRead++; continue;}
                                    //if (cd != '\n') foundRead = 0;
                                    if (cd != 0x09) foundRead = 0;
                                    else foundRead++;
                                }
                            }*/
                            int d = in.read(byteArray,0,byteArray.length);
                            while(d!=-1 && d!= byteArray.length)  {
                                int b= in.read(byteArray,d,byteArray.length-d);
                                if (b== -1) break;
                                d+=b;
                            }
                            //if (d!= byteArray.length-bytesRead) System.exit(0);
                            // Process receivedData
                        } catch (IOException e) {
                            byteArray = null;
                            continue;
                        }
                        Log.w("fnfnfnfnfnf","finished reading data "+byteArray.length);


                        RenderScript rs = RenderScript.create(getContext());
                        ScriptIntrinsicYuvToRGB yuvToRgbScript = ScriptIntrinsicYuvToRGB.create(rs, Element.U8_4(rs));

                        Type.Builder yuvTypeBuilder = new Type.Builder(rs, Element.U8(rs))
                                .setX(imagePreviewWidth * imagePreviewHeight * 3 / 2); // NV21 size
                        Allocation inAllocation = Allocation.createTyped(rs, yuvTypeBuilder.create(), Allocation.USAGE_SCRIPT);

                        Type.Builder rgbTypeBuilder = new Type.Builder(rs, Element.RGBA_8888(rs))
                                .setX(imagePreviewWidth)
                                .setY(imagePreviewHeight);
                        Allocation outAllocation = Allocation.createTyped(rs, rgbTypeBuilder.create(), Allocation.USAGE_SCRIPT);

                        inAllocation.copyFrom(byteArray);
                        yuvToRgbScript.setInput(inAllocation);
                        yuvToRgbScript.forEach(outAllocation);

                        Bitmap rgbBitmap = Bitmap.createBitmap(imagePreviewWidth, imagePreviewHeight, Bitmap.Config.ARGB_8888);
                        outAllocation.copyTo(rgbBitmap);

                        rs.destroy();

                        Bitmap bitmap = rgbBitmap;
                        if(bitmap == null){
                            Log.i("drdrdrdrdr"+byteArray.length,"Bitmap is null "+byteArray.length);
                            continue;
                        }
                        //dataQueue.add(bitmap);
                        //activitySupplier.get().runOnUiThread(() -> imageView.setImageBitmap(bitmap));
                        getActivity().runOnUiThread(() -> imageView.setImageBitmap(bitmap));

                        /*try {
                            canvas = mTextureView.lockCanvas();
                            if (canvas != null) {
                                // Clear canvas or draw background
                                //canvas.drawColor(Color.BLACK); // Example: clear with black
                                // Draw the bitmap
                                canvas.drawColor(Color.TRANSPARENT); // Clear previous content (optional)
                                canvas.drawBitmap(bitmap, 0, 0, null); // Draw at (0,0) with no paint
                            }

                        } finally {
                            if (canvas != null) {
                                mTextureView.unlockCanvasAndPost(canvas);
                            }
                        }
                        */
                        byteArray = null;
                        Log.i("bollalal", "added bitmap to queue");
                        //Thread.sleep(50);
                    } catch (Exception e) {
                        e.printStackTrace();
                    }

                }
            }
        })/*.start()*/;
    }

    @Override
    public void onPause() {
        closeCamera();
        stopBackgroundThread();
        //System.out.println("APPLICATION IN PAUSED STATE");
        super.onPause();
    }

    @Override
    public void onClick(View view) {
        /*if (view.getId() == R.id.video) {

                if (mIsRecordingVideo) {
                    stopRecordingVideo();
                } else {
                    startRecordingVideo();
                }

            }
            else if (view.getId()==R.id.info) {
                Activity activity = getActivity();
                if (null != activity) {
                    new AlertDialog.Builder(activity)
                            .setMessage(R.string.intro_message)
                            .setPositiveButton(android.R.string.ok, null)
                            .show();
                }

            }

         */

    }

    /**
     * Starts a background thread and its {@link Handler}.
     */
    private void startBackgroundThread() {
        mBackgroundThread = new HandlerThread("CameraBackground");
        mBackgroundThread.start();
        mBackgroundHandler = new Handler(mBackgroundThread.getLooper());
    }

    /**
     * Stops the background thread and its {@link Handler}.
     */
    private void stopBackgroundThread() {
        mBackgroundThread.quitSafely();
        try {
            mBackgroundThread.join();
            mBackgroundThread = null;
            mBackgroundHandler = null;
        } catch (InterruptedException e) {
            e.printStackTrace();
        }
    }

    /**
     * Gets whether you should show UI with rationale for requesting permissions.
     *
     * @param permissions The permissions your app wants to request.
     * @return Whether you can show permission rationale UI.
     */
    private boolean shouldShowRequestPermissionRationale(String[] permissions) {
        for (String permission : permissions) {
            if (FragmentCompat.shouldShowRequestPermissionRationale(this, permission)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Requests permissions needed for recording video.
     */
    private void requestVideoPermissions() {
        if (/*shouldShowRequestPermissionRationale(VIDEO_PERMISSIONS)*/!true) {
            new ConfirmationDialog().show(getChildFragmentManager(), FRAGMENT_DIALOG);
        } else {
            FragmentCompat.requestPermissions(this, VIDEO_PERMISSIONS, REQUEST_VIDEO_PERMISSIONS);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        Log.d(TAG, "onRequestPermissionsResult");
        if (requestCode == REQUEST_VIDEO_PERMISSIONS) {
            if (grantResults.length == VIDEO_PERMISSIONS.length) {
                for (int result : grantResults) {
                    if (result != PackageManager.PERMISSION_GRANTED) {
                        ErrorDialog.newInstance(getString(R.string.permission_request))
                                .show(getChildFragmentManager(), FRAGMENT_DIALOG);
                        break;
                    }
                }
            } else {
                ErrorDialog.newInstance(getString(R.string.permission_request))
                        .show(getChildFragmentManager(), FRAGMENT_DIALOG);
            }
        } else {
            super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        }
    }

    private boolean hasPermissionsGranted(String[] permissions) {
        for (String permission : permissions) {
            if (ActivityCompat.checkSelfPermission(getActivity(), permission)
                    != PackageManager.PERMISSION_GRANTED) {
                return false;
            }
        }
        return true;
    }

    /**
     * Tries to open a {@link CameraDevice}. The result is listened by `mStateCallback`.
     */
    @SuppressWarnings("MissingPermission")
    private void openCamera(int wwidth, int hheight) {

        if (!hasPermissionsGranted(VIDEO_PERMISSIONS)) {
            requestVideoPermissions();
            return;
        }
        final Activity activity = getActivity();
        if (null == activity || activity.isFinishing()) {
            return;
        }
        CameraManager manager = (CameraManager) activity.getSystemService(Context.CAMERA_SERVICE);
        try {
            Log.d(TAG, "tryAcquire");
            if (!mCameraOpenCloseLock.tryAcquire(2500, TimeUnit.MILLISECONDS)) {
                throw new RuntimeException("Time out waiting to lock camera opening.");
            }
            String cameraId = manager.getCameraIdList()[0];

            // Choose the sizes for camera preview and video recording
            CameraCharacteristics characteristics = manager.getCameraCharacteristics(cameraId);
            StreamConfigurationMap map = characteristics
                    .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            mSensorOrientation = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION);
            if (map == null) {
                throw new RuntimeException("Cannot get available preview/video sizes");
            }
            mVideoSize = chooseVideoSize(map.getOutputSizes(MediaRecorder.class));
            mPreviewSize = chooseOptimalSize(map.getOutputSizes(SurfaceTexture.class),
                    imagePreviewWidth, imagePreviewHeight, mVideoSize);
            int width = mPreviewSize.getWidth();
            int height = mPreviewSize.getHeight();

            int orientation = getResources().getConfiguration().orientation;
            if (orientation == Configuration.ORIENTATION_LANDSCAPE) {
                mTextureView.setAspectRatio(mPreviewSize.getWidth(), mPreviewSize.getHeight());
            } else {
                mTextureView.setAspectRatio(mPreviewSize.getHeight(), mPreviewSize.getWidth());
            }
            configureTransform(width, height);
            mMediaRecorder = new MediaRecorder();
            manager.openCamera(cameraId, mStateCallback, null);
        } catch (CameraAccessException e) {
            Toast.makeText(activity, "Cannot access the camera.", Toast.LENGTH_SHORT).show();
            activity.finish();
        } catch (NullPointerException e) {
            // Currently an NPE is thrown when the Camera2API is used but not supported on the
            // device this code runs.
            ErrorDialog.newInstance(getString(R.string.camera_error))
                    .show(getChildFragmentManager(), FRAGMENT_DIALOG);
        } catch (InterruptedException e) {
            throw new RuntimeException("Interrupted while trying to lock camera opening.");
        }
    }

    private void closeCamera() {
        try {
            mCameraOpenCloseLock.acquire();
            closePreviewSession();
            if (null != mCameraDevice) {
                mCameraDevice.close();
                mCameraDevice = null;
            }
            if (null != mMediaRecorder) {
                mMediaRecorder.release();
                mMediaRecorder = null;
            }
        } catch (InterruptedException e) {
            throw new RuntimeException("Interrupted while trying to lock camera closing.");
        } finally {
            mCameraOpenCloseLock.release();
        }
    }

    /**
     * Start the camera preview.
     */
    private void startPreview() {
        if (null == mCameraDevice || !mTextureView.isAvailable() || null == mPreviewSize) {
            return;
        }
        try {
            closePreviewSession();
            SurfaceTexture texture = mTextureView.getSurfaceTexture();
            assert texture != null;
            texture.setDefaultBufferSize(mPreviewSize.getWidth(), mPreviewSize.getHeight());
            mPreviewBuilder = mCameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);

            //Surface previewSurface = new Surface(texture);
            //mPreviewBuilder.addTarget(previewSurface);
            mPreviewBuilder.addTarget(imageReader.getSurface());

            mCameraDevice.createCaptureSession(List.of(/*previewSurface,*/imageReader.getSurface()),
                    new CameraCaptureSession.StateCallback() {

                        @Override
                        public void onConfigured(@NonNull CameraCaptureSession session) {
                            mPreviewSession = session;
                            updatePreview();
                        }

                        @Override
                        public void onConfigureFailed(@NonNull CameraCaptureSession session) {
                            Activity activity = getActivity();
                            if (null != activity) {
                                Toast.makeText(activity, "Failed", Toast.LENGTH_SHORT).show();
                            }
                        }

                    }, mBackgroundHandler);
        } catch (CameraAccessException e) {
            e.printStackTrace();
        }
    }

    /**
     * Update the camera preview. {@link #startPreview()} needs to be called in advance.
     */
    private void updatePreview() {
        if (null == mCameraDevice) {
            return;
        }
        try {
            setUpCaptureRequestBuilder(mPreviewBuilder);
            HandlerThread thread = new HandlerThread("CameraPreview");
            thread.start();
            mPreviewSession.setRepeatingRequest(mPreviewBuilder.build(), null, mBackgroundHandler);
        } catch (CameraAccessException e) {
            e.printStackTrace();
        }
    }

    private void setUpCaptureRequestBuilder(CaptureRequest.Builder builder) {
        builder.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO);
    }

    /**
     * Configures the necessary {@link android.graphics.Matrix} transformation to `mTextureView`.
     * This method should not to be called until the camera preview size is determined in
     * openCamera, or until the size of `mTextureView` is fixed.
     *
     * @param viewWidth  The width of `mTextureView`
     * @param viewHeight The height of `mTextureView`
     */
    private void configureTransform(int viewWidth, int viewHeight) {
        Activity activity = getActivity();
        if (null == mTextureView || null == mPreviewSize || null == activity) {
            return;
        }
        int rotation = activity.getWindowManager().getDefaultDisplay().getRotation();
        Matrix matrix = new Matrix();
        RectF viewRect = new RectF(0, 0, viewWidth, viewHeight);
        RectF bufferRect = new RectF(0, 0, mPreviewSize.getHeight(), mPreviewSize.getWidth());
        float centerX = viewRect.centerX();
        float centerY = viewRect.centerY();
        if (Surface.ROTATION_90 == rotation || Surface.ROTATION_270 == rotation) {
            bufferRect.offset(centerX - bufferRect.centerX(), centerY - bufferRect.centerY());
            matrix.setRectToRect(viewRect, bufferRect, Matrix.ScaleToFit.FILL);
            float scale = Math.max(
                    (float) viewHeight / mPreviewSize.getHeight(),
                    (float) viewWidth / mPreviewSize.getWidth());
            matrix.postScale(scale, scale, centerX, centerY);
            matrix.postRotate(90 * (rotation - 2), centerX, centerY);
        }
        mTextureView.setTransform(matrix);
        imageView.setRotation(90);
        imageView.setScaleType(ImageView.ScaleType.CENTER);
        imageView.requestLayout();
        //imageView.setImageMatrix(matrix);
        //Matrix matrix2 = new Matrix();
        //float pivotX = imageView.getDrawable().getBounds().width() / 2f;
        //float pivotY = imageView.getDrawable().getBounds().height() / 2f;
        //matrix2.postRotate(90, pivotX, pivotY);
        //imageView.setImageMatrix(matrix2);
    }

    private void closePreviewSession() {
        if (mPreviewSession != null) {
            mPreviewSession.close();
            mPreviewSession = null;
        }
    }

    private void initializeImageReader(int width, int height){
        if (imageReader==null) {
            imageReader = ImageReader.newInstance(width, height, ImageFormat.YV12, 3);
            /*int mYSize = mTextureView.getWidth()*mTextureView.getHeight();
            int mUVSize = mYSize/4;
            int mFrameSize = mYSize+(mUVSize*2);
            byte[] tempYbuffer = new byte[mYSize];
            byte[] tempUbuffer = new byte[mUVSize];
            byte[] tempVbuffer = new byte[mUVSize]; */

            ImageReader.OnImageAvailableListener mImageAvailListener = new ImageReader.OnImageAvailableListener() {
                @RequiresApi(api = Build.VERSION_CODES.M)
                @Override
                public void onImageAvailable(ImageReader reader) {
                    //when a buffer is available from the camera
                    //get the image
                    //Log.i("LOL","ON AVAILABLE CALLED HEE");
                    Image image = reader.acquireLatestImage();

                    if (image == null) return;

                    if (image.getFormat() != ImageFormat.YUV_420_888) {
                        throw new IllegalArgumentException("Invalid image format (must be YUV_420_888)");
                    }

                    final int imageWidth  = image.getWidth();
                    final int imageHeight = image.getHeight();
                    System.out.println("height "+imageHeight+" width "+imageWidth);
                    System.out.println("image planes "+image.getPlanes()[1].getPixelStride()+" "+image.getPlanes()[2].getPixelStride());



                    /*
                    ByteBuffer yBuffer = image.getPlanes()[0].getBuffer();
                    ByteBuffer uBuffer = image.getPlanes()[1].getBuffer();
                    ByteBuffer vBuffer = image.getPlanes()[2].getBuffer();
                    System.out.println("image planes "+image.getPlanes()[1].getPixelStride()+" "+image.getPlanes()[2].getPixelStride());
                    int ySize = yBuffer.remaining();
                    int uSize = uBuffer.remaining();
                    int vSize = vBuffer.remaining();

                    byte[] nv21 = new byte[ySize + uSize + vSize];

                    // Copy Y plane
                    yBuffer.get(nv21, 0, ySize);

                    //my phone is nv12
                    // Copy V and U planes (interleaved for NV21)
                    // Note: The order of U and V might vary depending on the specific YUV_420_888 variant,
                    // but NV21 expects V then U.
                    uBuffer.get(nv21, ySize, uSize);
                    vBuffer.get(nv21, ySize + uSize, vSize);

                    image.close(); // Important to close the image}

                    dataQueue.offer(nv21);*/


                    ByteBuffer y = image.getPlanes()[0].getBuffer();
                    ByteBuffer cr = image.getPlanes()[1].getBuffer(); /* v*/
                    ByteBuffer cb = image.getPlanes()[2].getBuffer(); /* U */
                    ByteBuffer ib = ByteBuffer.allocate(y.capacity()+cr.capacity()+cb.capacity());

                    ib.put(y);
                    ib.put(cr);
                    ib.put(cb);
                    //System.out.println("size of y "+y.capacity()+" size of v "+cr.capacity()+" size of u "+cb.capacity());
                    dataQueue.offer(fromYV12toNV21(ib.array(),image.getWidth(),image.getHeight()));
                    //dataQueue.offer(ib.array());
                    /*
                    byte[] nv21 = fromYV12toNV21(ib.array(),image.getWidth(),image.getHeight());

                    YuvImage yuvImage = new YuvImage(nv21,
                            ImageFormat.NV21, image.getWidth(), image.getHeight(), null);

                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    yuvImage.compressToJpeg(new Rect(0, 0,
                            image.getWidth(), image.getHeight()), 50, out);
                    byte[] imageBytes = out.toByteArray();
                    Bitmap bm = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.length);
                    Bitmap bitmap = bm;

                    System.out.println("BITMAP CREATED UST NOW");
                    getActivity().runOnUiThread(() -> imageView.setImageBitmap(bitmap));

                    //bitmapQueue.offer(bitmap);*/
                    image.close();

                }

            };


            imageReader.setOnImageAvailableListener(mImageAvailListener, mBackgroundHandler);

        }
    }

    public static byte[] fromYV12toNV21(@NonNull final byte[] yv12,
                                        final int width,
                                        final int height) {
        byte[] nv21 = new byte[yv12.length];
        final int size = width * height;
        System.out.println(size+" ssiizzeee "+ yv12.length+" lleength "+ yv12.length/size+" fraction ");
        final int quarter = (yv12.length-size)/2;
        final int vPosition = size; // This is where V starts
        final int uPosition = size + quarter; // This is where U starts

        System.arraycopy(yv12, 0, nv21, 0, size); // Y is same

        for (int i = 0; i < quarter; i++) {
            nv21[size + i * 2] = yv12[vPosition + i]; // For NV21, V first
            nv21[size + i * 2 + 1] = yv12[uPosition + i]; // For Nv21, U second
        }
        return nv21;
    }

    /**
     * Compares two {@code Size}s based on their areas.
     */
    static class CompareSizesByArea implements Comparator<Size> {

        @Override
        public int compare(Size lhs, Size rhs) {
            // We cast here to ensure the multiplications won't overflow
            return Long.signum((long) lhs.getWidth() * lhs.getHeight() -
                    (long) rhs.getWidth() * rhs.getHeight());
        }

    }
    public static class ErrorDialog extends DialogFragment {

        private static final String ARG_MESSAGE = "message";

        public static ErrorDialog newInstance(String message) {
            ErrorDialog dialog = new ErrorDialog();
            Bundle args = new Bundle();
            args.putString(ARG_MESSAGE, message);
            dialog.setArguments(args);
            return dialog;
        }

        @Override
        public Dialog onCreateDialog(Bundle savedInstanceState) {
            final Activity activity = getActivity();
            return new AlertDialog.Builder(activity)
                    .setMessage(getArguments().getString(ARG_MESSAGE))
                    .setPositiveButton(android.R.string.ok, new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialogInterface, int i) {
                            activity.finish();
                        }
                    })
                    .create();
        }

    }

    public static class ConfirmationDialog extends DialogFragment {

        @Override
        public Dialog onCreateDialog(Bundle savedInstanceState) {
            final Fragment parent = getParentFragment();
            return new AlertDialog.Builder(getActivity())
                    .setMessage(R.string.permission_request)
                    .setPositiveButton(android.R.string.ok, new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            FragmentCompat.requestPermissions(parent, VIDEO_PERMISSIONS,
                                    REQUEST_VIDEO_PERMISSIONS);
                        }
                    })
                    .setNegativeButton(android.R.string.cancel,
                            new DialogInterface.OnClickListener() {
                                @Override
                                public void onClick(DialogInterface dialog, int which) {
                                    parent.getActivity().finish();
                                }
                            })
                    .create();
        }

    }



}